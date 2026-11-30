package app.companion.screens

import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.HelpContacts
import app.companion.core.evening.AgendaCollector
import app.companion.core.evening.AgendaItem
import app.companion.core.evening.EveningInput
import app.companion.core.history.HistorySummaryBuilder
import app.companion.core.history.PatternAnalyzer
import app.companion.core.model.Language
import app.companion.core.model.ScenarioId
import app.companion.core.plan.PlanExclusions
import app.companion.core.plan.Recommendation
import app.companion.core.plan.TomorrowPlan
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SaveResult
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionRecorder
import app.companion.core.record.SessionStore
import app.companion.core.record.upsertWithRetry
import app.companion.core.scenario.ScenarioLibrary
import app.companion.core.speech.SpeechEngine
import app.companion.core.speech.SpeechStatus
import app.companion.core.time.Clock
import app.companion.ui.evening.EveningStore
import app.companion.ui.evening.EveningVoiceInput
import app.companion.ui.evening.VoiceReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Журнал открытой записи вечернего диалога (14.10): события `EveningViewModel.onEvent` пишутся по порядку
 * через отдельный [SessionRecorder]. Если процесс завершится до сохранения, `closeOpenRecordsAfterCrash`
 * соберёт запись из журнала при следующем запуске.
 */
class EveningJournal(private val recorder: SessionRecorder, scope: CoroutineScope) {
    private sealed interface Item {
        data class Event(val event: RecordEvent) : Item
        data class Flush(val done: CompletableDeferred<Unit>) : Item
    }

    private val queue = Channel<Item>(Channel.UNLIMITED)
    private val worker: Job = scope.launch {
        for (item in queue) {
            when (item) {
                is Item.Event -> try {
                    recorder.append(item.event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Событие не попало в журнал; итоговая запись сохраняется целиком при завершении диалога.
                }
                is Item.Flush -> item.done.complete(Unit)
            }
        }
    }

    /** Открывает журнал записи вида «вечер» и возвращает её идентификатор. */
    suspend fun begin(): RecordId = recorder.open(RecordKind.EVENING)

    fun append(event: RecordEvent) {
        queue.trySend(Item.Event(event))
    }

    /** Ждёт, пока все уже переданные события записаны. */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        if (queue.trySend(Item.Flush(done)).isSuccess) done.await()
    }

    /** Запись сохранена: журнал больше не нужен; уже переданные события дописываются. */
    fun close() {
        queue.close()
    }
}

/**
 * Сохранение результатов вечернего диалога в Session_Store. План_на_завтра входит в журнал событием
 * `RecordEvent.Plan` (оно приходит до `SavePlan`), поэтому [savePlan] ждёт записи журнала; в Session_Store
 * План попадает вместе с закрытой записью. Запись сохраняется с повторами (14.9).
 */
class EveningRecordStore(
    private val journal: EveningJournal,
    private val sessions: SessionStore,
    private val onSaved: () -> Unit,
) : EveningStore {
    override suspend fun savePlan(plan: TomorrowPlan, noRecommendations: Boolean): Boolean {
        journal.flush()
        return true
    }

    override suspend fun saveRecord(record: EveningRecord): Boolean {
        journal.flush()
        val saved = sessions.upsertWithRetry(record) == SaveResult.Saved
        if (saved) {
            journal.close()
            onSaved()
        }
        return saved
    }
}

/**
 * Данные для вечернего диалога: записи сегодняшнего дня, Повестка_вечера, паттерны и Сводка_истории
 * за 30 дней, выполненные Рекомендации прошлого Плана_на_завтра и исключения «не подходит» (12, 13).
 */
class EveningPreparer(
    private val sessions: SessionStore,
    private val agenda: AgendaCollector,
    private val library: ScenarioLibrary,
    private val clock: Clock,
    private val contacts: () -> HelpContacts,
    private val llmAvailable: () -> Boolean,
) {
    suspend fun prepare(language: Language, journal: EveningJournal): EveningInput {
        val now = clock.now()
        val zone = clock.zone()
        val dayStart = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
        val until = now.plusSeconds(1)
        val history = sessions.range(now.minus(PatternAnalyzer.STATS_WINDOW), until)
        val today = history.filter { !it.startedAt.toInstant().isBefore(dayStart) }
        val analyzer = PatternAnalyzer()
        val patterns = analyzer.patterns(history, now)
        val summary = HistorySummaryBuilder().build(analyzer.stats(history, now), patterns, library, language)
        val evenings = history.filterIsInstance<EveningRecord>().filter { it.endedAt != null }
        val previous = evenings.filter { it.startedAt.toInstant().isBefore(dayStart) }.maxByOrNull { it.startedAt.epochSeconds }
        val done = previous?.plan?.recommendations.orEmpty()
            .filter { it.doneAt != null }
            .map { Recommendation(it.id, it.text, scenarioId = null) }
        val items = agenda.items().filter { !it.at.toInstant().isBefore(dayStart) }.ifEmpty { agendaFromRecords(today, language) }
        val recordId = journal.begin()
        return EveningInput(
            recordId = recordId,
            todayRecords = today,
            agenda = items,
            patterns = patterns,
            historySummary = summary,
            yesterdayDone = done,
            excluded = PlanExclusions.fromRecords(evenings),
            llmAvailable = llmAvailable(),
            callRole = callRole(contacts()),
        )
    }

    /** Повестка из сохранённых записей, если процесс перезапускался после срабатываний (имена — из Библиотеки). */
    private fun agendaFromRecords(today: List<SessionRecord>, language: Language): List<AgendaItem> =
        today.filterIsInstance<ActiveSessionRecord>().flatMap { it.agenda }.sortedBy { it.at.epochSeconds }.map { entry ->
            val id = ScenarioId(entry.scenarioId)
            val name = library.byId(id)?.name?.let { it[language] ?: it[Language.EN] } ?: entry.scenarioId
            AgendaItem(id, name, entry.level, emptyList(), entry.at, entry.success)
        }

    private fun callRole(contacts: HelpContacts): ContactRole =
        if (!contacts.isConfigured(ContactRole.CURATOR) && contacts.isConfigured(ContactRole.TRUSTED_PERSON)) {
            ContactRole.TRUSTED_PERSON
        } else {
            ContactRole.CURATOR
        }
}

/**
 * Голосовой ввод вечернего диалога поверх общего Speech_Engine: микрофон включается только внутри [listen]
 * и выключается при возврате или отмене (12.14). Пока идёт Активная_сессия, микрофон занят ею, и реплика
 * считается нераспознанной. Фрагменты собираются до паузы [silenceMs] или до [maxMs].
 */
class SpeechEveningInput(
    private val engine: SpeechEngine,
    private val sessionRunning: () -> Boolean,
    private val firstFragmentMs: Long = 10_000,
    private val silenceMs: Long = 1_500,
    private val maxMs: Long = 30_000,
) : EveningVoiceInput {
    override suspend fun listen(language: Language): VoiceReply {
        if (sessionRunning()) return VoiceReply.NotRecognized
        val parts = mutableListOf<String>()
        try {
            coroutineScope {
                val fragments = Channel<String>(Channel.UNLIMITED)
                val reader = launch { engine.fragments.collect { fragments.send(it) } }
                engine.start(language)
                if (engine.status.value in UNUSABLE) {
                    reader.cancel()
                    return@coroutineScope
                }
                withTimeoutOrNull(maxMs) {
                    val first = withTimeoutOrNull(firstFragmentMs) { fragments.receive() }
                    if (first != null) {
                        parts += first
                        while (true) parts += withTimeoutOrNull(silenceMs) { fragments.receive() } ?: break
                    }
                }
                reader.cancel()
            }
        } finally {
            engine.stop()
        }
        val text = parts.joinToString(" ").trim()
        return if (text.isEmpty()) VoiceReply.NotRecognized else VoiceReply.Recognized(text)
    }

    private companion object {
        /** Распознавание этого языка не установлено, выключено после сбоев или микрофон занят (7.4, 7.5, 5.8). */
        val UNUSABLE = setOf(SpeechStatus.UNAVAILABLE_LANGUAGE, SpeechStatus.TEMPORARILY_UNAVAILABLE, SpeechStatus.MIC_BUSY)
    }
}
