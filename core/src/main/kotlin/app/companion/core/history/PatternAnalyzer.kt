package app.companion.core.history

import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.DayRating
import app.companion.core.record.EveningRecord
import app.companion.core.record.SessionRecord
import app.companion.core.time.Timestamp
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

/** Паттерн: Сценарий выше зелёного сработал не менее 3 раз за последние 7 дней (20.4). */
data class Pattern(val scenarioId: ScenarioId, val countLast7Days: Int)

/** Части суток (20.2): 00:00–05:59, 06:00–11:59, 12:00–17:59, 18:00–23:59. */
enum class DayPart {
    NIGHT, MORNING, AFTERNOON, EVENING;

    companion object {
        fun ofHour(hour: Int): DayPart = when (hour) {
            in 0..5 -> NIGHT
            in 6..11 -> MORNING
            in 12..17 -> AFTERNOON
            else -> EVENING
        }
    }
}

/** Статистика за последние 30 дней (20.2). Карты отсортированы по ключу. */
data class HistoryStats(
    val perScenario: Map<ScenarioId, Int>,
    val perDayPart: Map<DayPart, Int>,
    val perWeekday: Map<DayOfWeek, Int>,
    /** Средняя оценка дня; null, если ни одной оценки нет. */
    val averageRating: Double?,
    /** Доля выполненных Рекомендаций 0..1; null, если Рекомендаций нет. */
    val recommendationsDoneShare: Double?,
)

/**
 * Анализ Истории на устройстве, без LLM_Client и сети (20.7). Чистые функции: результат зависит только
 * от входного списка и момента [now], порядок записей не важен (20.5). Удалённые записи просто не
 * передаются во входной список (20.6).
 *
 * Срабатывание относится к окну по своему времени; оценка дня и Рекомендации — по времени начала
 * вечерней записи. Окно: `now - N дней < t <= now`.
 */
class PatternAnalyzer {

    fun stats(records: List<SessionRecord>, now: Instant): HistoryStats {
        val from = now.minus(STATS_WINDOW)
        val triggers = triggersIn(records, from, now)

        val perScenario = triggers.groupingBy { ScenarioId(it.scenarioId) }.eachCount()
            .toSortedMap(compareBy { it.value })
        val perDayPart = sortedMapOf<DayPart, Int>()
        val perWeekday = sortedMapOf<DayOfWeek, Int>()
        for (t in triggers) {
            val local = local(t.at)
            perDayPart.merge(DayPart.ofHour(local.hour), 1, Int::plus)
            perWeekday.merge(local.dayOfWeek, 1, Int::plus)
        }

        val evenings = records.filterIsInstance<EveningRecord>().filter { inWindow(it.startedAt, from, now) }
        val ratings = evenings.mapNotNull { (it.rating as? DayRating.Value)?.v }
        val recommendations = evenings.flatMap { it.plan?.recommendations.orEmpty() }

        return HistoryStats(
            perScenario = perScenario,
            perDayPart = perDayPart,
            perWeekday = perWeekday,
            averageRating = if (ratings.isEmpty()) null else ratings.sum().toDouble() / ratings.size,
            recommendationsDoneShare = if (recommendations.isEmpty()) null
            else recommendations.count { it.doneAt != null }.toDouble() / recommendations.size,
        )
    }

    /** Паттерны по убыванию числа срабатываний, затем по id. */
    fun patterns(records: List<SessionRecord>, now: Instant): List<Pattern> =
        triggersIn(records, now.minus(PATTERN_WINDOW), now)
            .filter { it.level > Level.GREEN }
            .groupingBy { it.scenarioId }
            .eachCount()
            .filterValues { it >= PATTERN_THRESHOLD }
            .map { (id, count) -> Pattern(ScenarioId(id), count) }
            .sortedWith(compareByDescending<Pattern> { it.countLast7Days }.thenBy { it.scenarioId.value })

    private fun triggersIn(records: List<SessionRecord>, from: Instant, to: Instant) =
        records.filterIsInstance<ActiveSessionRecord>()
            .flatMap { it.triggers }
            .filter { inWindow(it.at, from, to) }

    private fun inWindow(t: Timestamp, from: Instant, to: Instant): Boolean {
        val i = t.toInstant()
        return i.isAfter(from) && !i.isAfter(to)
    }

    private fun local(t: Timestamp): ZonedDateTime = ZonedDateTime.ofInstant(t.toInstant(), t.zone())

    companion object {
        val STATS_WINDOW: Duration = Duration.ofDays(30)
        val PATTERN_WINDOW: Duration = Duration.ofDays(7)
        const val PATTERN_THRESHOLD = 3
    }
}
