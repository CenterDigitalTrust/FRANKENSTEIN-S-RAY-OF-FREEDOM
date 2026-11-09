package app.companion.core.evening

import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.record.AgendaEntry
import app.companion.core.record.RecordEvent
import app.companion.core.record.SessionRecorder
import app.companion.core.time.Timestamp
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Собирает Повестку_вечера из произнесённых днём Подсказок (10.14, 10.15).
 * Жёлтый, оранжевый и красный Уровни добавляются как обычные элементы; зелёный — как успех
 * и учитывается как Положительный_отклик в Записи_сессии. В элемент попадают только идентификатор,
 * название Сценария, Уровень, текстовые метки Признаков и время, без расшифровок речи (6.12, 14.5).
 */
class AgendaCollector(private val recorder: SessionRecorder) {
    private val mutex = Mutex()
    private val items = mutableListOf<AgendaItem>()

    /** Voice_Output завершил произнесение Подсказки по [scenario] с Уровнем [level]. */
    suspend fun onSpoken(scenario: Scenario, scenarioName: String, level: Level, signLabels: List<String>, at: Timestamp) {
        val success = level == Level.GREEN
        mutex.withLock { items += AgendaItem(scenario.id, scenarioName, level, signLabels, at, success) }
        recorder.append(RecordEvent.Agenda(AgendaEntry(scenario.id.value, level, at, success)))
        if (success) recorder.append(RecordEvent.Positive(at))
    }

    /** Элементы Повестки_вечера в порядке добавления. */
    suspend fun items(): List<AgendaItem> = mutex.withLock { items.toList() }

    /** Очищает Повестку, например после завершения вечернего диалога. */
    suspend fun clear() = mutex.withLock { items.clear() }
}
