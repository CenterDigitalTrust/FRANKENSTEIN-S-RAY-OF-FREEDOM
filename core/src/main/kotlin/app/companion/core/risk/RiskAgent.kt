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
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.VoiceOutput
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
 *   и Статическая_подсказка в Voice_Output (≤ 2 с).
 * - Остальные Уровни — проверка [PromptRateLimiter], текст по Требованию 16 через [PromptSource] (≤ 4 с),
 *   после завершённого произнесения — учёт в ограничителе, запись, Повестка_вечера и
 *   [EscalationManager.afterDelivered].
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
    private val voice: VoiceOutput,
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
            val result = speak(text, ctx.language)
            if (result == SpeakResult.Completed) onCompleted(match, ctx, text, source) else notSpoken(match, ctx, t0)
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
                    val result = speak(outcome.text, ctx.language)
                    if (result == SpeakResult.Completed) {
                        onCompleted(match, ctx, outcome.text, outcome.source)
                        // До задачи 11.11 доставкой считается только завершённая речь, поэтому SPOKEN.
                        // В 11.11 сюда придёт режим из PromptOutput.deliver (речь или Тихое_уведомление_подсказки).
                        escalation.afterDelivered(match, DeliveryMode.SPOKEN, ctx)
                    } else {
                        notSpoken(match, ctx, t0) // 10.13: не учитывается в ограничениях
                    }
                }
            }
        } finally {
            mutex.withLock { promptBusy = false }
        }
    }

    private suspend fun onCompleted(match: Match, ctx: DialogueContext, text: String, source: TextSource) {
        val at = clock.timestamp()
        mutex.withLock {
            limiter.onCompleted(match.scenario.id, match.level, at.toInstant())
            lastSpoken = if (match.level == Level.RED) null else Spoken(match.scenario.id, at)
        }
        val labels = labels(match, ctx.language)
        record(trigger(match, ctx, at, TriggerOutcome.SPOKEN, text = text, source = source, labels = labels))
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

    private suspend fun speak(text: String, language: Language): SpeakResult = try {
        // До задачи 11.11 (переход на PromptOutput.deliver) Подсказки идут только в Приватный_аудиовывод (8.3).
        voice.speak(text, language, OutputRoute.PRIVATE_ONLY)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SpeakResult.Failed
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
    ) = TriggerEntry(
        at = at,
        scenarioId = match.scenario.id.value,
        level = match.level,
        signLabels = labels,
        outcome = outcome,
        promptText = text,
        source = source,
        suppression = suppression,
    )

    private fun labels(match: Match, language: Language): List<String> =
        match.scenario.signs.filter { it.id in match.matchedSigns }
            .map { it.label[language] ?: it.label[Language.EN] ?: it.id.value }

    private fun scenarioName(match: Match, language: Language): String =
        match.scenario.name[language] ?: match.scenario.name[Language.EN] ?: match.scenario.id.value
}
