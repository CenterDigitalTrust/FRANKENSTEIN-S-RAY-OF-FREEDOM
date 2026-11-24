package app.companion.core.risk

import app.companion.core.escalation.EscalationManager
import app.companion.core.evening.AgendaCollector
import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.model.SignId
import app.companion.core.record.RecordEvent
import app.companion.core.record.SessionRecorder
import app.companion.core.record.TriggerEntry
import app.companion.core.record.TriggerOutcome
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.SignWindow
import app.companion.core.speech.DeliveryMode
import app.companion.core.speech.DeliveryResult
import app.companion.core.speech.PromptOutput
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Risk_Agent: дневные Подсказки по диаграмме «Дневная подсказка (включая красный путь)».
 *
 * - Нет совпадения — ничего не произносится и не записывается (10.11).
 * - Красный Уровень — без LLM и без ограничений частоты (10.3, 18.9): сразу [EscalationManager.onRed]
 *   и Статическая_подсказка через [PromptOutput.deliver] (≤ 2 с).
 * - Остальные Уровни — проверка [PromptRateLimiter], текст по Требованию 16 через [PromptSource] (≤ 4 с),
 *   доставка через [PromptOutput.deliver], затем учёт в ограничителе, запись, Повестка_вечера и
 *   [EscalationManager.afterDelivered] с фактическим способом доставки.
 *
 * Итоги [DeliveryResult.Spoken] и [DeliveryResult.SilentNotification] обрабатываются одинаково (10.16):
 * момент окончания речи или публикации уведомления — момент завершения произнесения. К нему применяются
 * повтор Сценария и лимит в час (10.5, 10.6), запись с `delivery` (10.7), окно команды отклонения (10.10),
 * Повестка_вечера и Положительные_отклики (10.14, 10.15). [DeliveryResult.NotDelivered] записывается как
 * «не произнесено», не повторяется и в ограничениях не учитывается (10.13).
 *
 * Расшифровка речи используется только для поиска Признаков и команды отклонения и сразу
 * отбрасывается (6.9): она не сохраняется в полях, не пишется в журнал и не попадает в записи и запросы.
 *
 * Пока произносится Подсказка ниже красного, новые наборы ниже красного не обрабатываются:
 * одна Подсказка за раз. Красный Уровень обрабатывается всегда, кроме уже идущего красного эпизода.
 */
class RiskAgent(
    private val matcher: ScenarioMatcher,
    private val limiter: PromptRateLimiter,
    private val prompts: PromptSource,
    private val output: PromptOutput,
    private val escalation: EscalationManager,
    private val recorder: SessionRecorder,
    private val agenda: AgendaCollector,
    private val clock: Clock,
    private val context: () -> DialogueContext,
    private val keywords: KeywordSignSource? = null,
    private val danger: DangerSignalDetector? = null,
    private val window: SignWindow? = null,
) {
    /** Последняя завершённая Подсказка ниже красного: для команды отклонения (10.10). */
    private class Spoken(val scenarioId: ScenarioId, val triggerAt: Timestamp)

    private val mutex = Mutex()
    private var lastSpoken: Spoken? = null
    private var promptBusy = false
    private var redBusy = false

    /**
     * Фрагмент дневной расшифровки речи. Из него извлекаются Признаки ([KeywordSignSource],
     * [DangerSignalDetector]) и команда отклонения; сам текст дальше не передаётся (6.9).
     */
    suspend fun onTranscript(fragment: String) {
        val ctx = context()
        val signs = keywords?.detect(fragment, ctx.language).orEmpty() +
            danger?.detect(fragment, ctx.language).orEmpty()
        val dismiss = isDismissCommand(fragment, ctx)
        // Дальше используются только идентификаторы Признаков и флаг команды.
        if (dismiss) dismissLast()
        if (signs.isNotEmpty()) onSigns(window?.add(signs) ?: signs)
    }

    /** Реплика Пользователя: проверяется только команда отклонения (10.10); текст не сохраняется. */
    suspend fun onUserUtterance(text: String) {
        if (isDismissCommand(text, context())) dismissLast()
    }

    /** Текущий набор Признаков из окна (10.1). */
    suspend fun onSigns(signs: Set<SignId>) {
        val t0 = clock.timestamp()
        val match = matcher.select(signs) ?: return // 10.11
        val ctx = context()
        if (match.level == Level.RED) red(match, ctx, t0) else regular(match, ctx, t0)
    }

    private suspend fun red(match: Match, ctx: DialogueContext, t0: Timestamp) {
        if (!mutex.withLock { if (redBusy) false else { redBusy = true; true } }) return
        try {
            escalation.onRed(match.scenario, t0)
            val (text, source) = when (val outcome = prompts.dayPrompt(match, match.matchedSigns, ctx, t0)) {
                is PromptOutcome.Speak -> {
                    recordReplacements(outcome)
                    outcome.text to outcome.source
                }
                // Для красного Уровня Подсказка произносится всегда (10.4 касается Уровней ниже красного).
                is PromptOutcome.RejectedFormat -> {
                    recordReplacements(outcome)
                    prompts.staticPrompt(match, ctx) to TextSource.STATIC
                }
            }
            // Красный: без afterDelivered — оранжевого предложения нет, экран помощи уже показан в onRed (18.4).
            when (val result = deliver(text, ctx.language)) {
                is Delivered -> onCompleted(match, ctx, text, source, result)
                null -> notSpoken(match, ctx, t0)
            }
            window?.clear()
        } finally {
            mutex.withLock { redBusy = false }
        }
    }

    private suspend fun regular(match: Match, ctx: DialogueContext, t0: Timestamp) {
        val id = match.scenario.id
        val decision = mutex.withLock {
            if (promptBusy) return
            limiter.check(id, match.level, clock.now()).also { if (it == RateDecision.Allowed) promptBusy = true }
        }
        if (decision is RateDecision.Suppressed) {
            record(trigger(match, ctx, t0, TriggerOutcome.SUPPRESSED, suppression = decision.reason))
            return
        }
        try {
            when (val outcome = prompts.dayPrompt(match, match.matchedSigns, ctx, t0)) {
                is PromptOutcome.RejectedFormat -> {
                    recordReplacements(outcome)
                    record(trigger(match, ctx, t0, TriggerOutcome.REJECTED_FORMAT))
                }
                is PromptOutcome.Speak -> {
                    recordReplacements(outcome)
                    when (val result = deliver(outcome.text, ctx.language)) {
                        is Delivered -> {
                            onCompleted(match, ctx, outcome.text, outcome.source, result)
                            escalation.afterDelivered(match, result.mode, ctx) // 18.1–18.3
                        }
                        null -> notSpoken(match, ctx, t0) // 10.13: не повторяется и не учитывается в ограничениях
                    }
                }
            }
        } finally {
            mutex.withLock { promptBusy = false }
        }
    }

    /** Подсказка дошла до Пользователя: речь окончена или Тихое_уведомление_подсказки опубликовано в [at]. */
    private class Delivered(val at: Timestamp, val mode: DeliveryMode)

    private suspend fun onCompleted(
        match: Match,
        ctx: DialogueContext,
        text: String,
        source: TextSource,
        delivered: Delivered,
    ) {
        val at = delivered.at
        mutex.withLock {
            limiter.onCompleted(match.scenario.id, match.level, at.toInstant())
            lastSpoken = if (match.level == Level.RED) null else Spoken(match.scenario.id, at)
        }
        val labels = labels(match, ctx.language)
        record(
            trigger(
                match, ctx, at, TriggerOutcome.SPOKEN,
                text = text, source = source, labels = labels, delivery = delivered.mode,
            ),
        )
        agenda.onSpoken(match.scenario, scenarioName(match, ctx.language), match.level, labels, at)
    }

    private suspend fun notSpoken(match: Match, ctx: DialogueContext, t0: Timestamp) =
        record(trigger(match, ctx, t0, TriggerOutcome.NOT_SPOKEN))

    /** Команда отклонения в пределах 30 с после завершения Подсказки ниже красного (10.10). */
    private suspend fun dismissLast() {
        val now = clock.timestamp()
        val dismissed = mutex.withLock {
            val last = lastSpoken ?: return@withLock null
            if (!limiter.onDismissed(last.scenarioId, now.toInstant())) return@withLock null
            lastSpoken = null
            last
        } ?: return
        recorder.append(RecordEvent.TriggerDismissed(now, dismissed.scenarioId.value, dismissed.triggerAt))
    }

    /**
     * Единственный путь Подсказки к Пользователю (8.1, 8.3). `null` — не доставлена (10.13):
     * [DeliveryResult.NotDelivered] или исключение реализации [PromptOutput]. Повторной доставки нет.
     */
    private suspend fun deliver(text: String, language: Language): Delivered? = try {
        when (val result = output.deliver(text, language)) {
            is DeliveryResult.Spoken -> Delivered(result.at, DeliveryMode.SPOKEN)
            is DeliveryResult.SilentNotification -> Delivered(result.at, DeliveryMode.SILENT_NOTIFICATION)
            DeliveryResult.NotDelivered -> null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun isDismissCommand(text: String, ctx: DialogueContext): Boolean =
        PhraseMatcher(ctx.pack.lists.dismissCommands).containsAny(text)

    private suspend fun recordReplacements(outcome: PromptOutcome) =
        outcome.replacements.forEach { recorder.append(RecordEvent.Replacement(it)) }

    private suspend fun record(entry: TriggerEntry) = recorder.append(RecordEvent.Trigger(entry))

    private fun trigger(
        match: Match,
        ctx: DialogueContext,
        at: Timestamp,
        outcome: TriggerOutcome,
        text: String? = null,
        source: TextSource? = null,
        suppression: SuppressionReason? = null,
        labels: List<String> = labels(match, ctx.language),
        delivery: DeliveryMode? = null,
    ) = TriggerEntry(
        at = at,
        scenarioId = match.scenario.id.value,
        level = match.level,
        signLabels = labels,
        outcome = outcome,
        promptText = text,
        source = source,
        suppression = suppression,
        delivery = delivery,
    )

    private fun labels(match: Match, language: Language): List<String> =
        match.scenario.signs.filter { it.id in match.matchedSigns }
            .map { it.label[language] ?: it.label[Language.EN] ?: it.id.value }

    private fun scenarioName(match: Match, language: Language): String =
        match.scenario.name[language] ?: match.scenario.name[Language.EN] ?: match.scenario.id.value
}
