package app.companion.core.record

import app.companion.core.time.Timestamp

/**
 * Проверка инвариантов 14.7. Возвращает коды нарушений без содержимого записи,
 * поэтому их можно писать в журнал через [AppLogger]. Пустой список: запись корректна.
 * Для открытой записи (`endedAt == null`) верхняя граница интервала не проверяется.
 */
object RecordInvariants {
    const val START_AFTER_END = "start_after_end"
    const val PAUSE_OUTSIDE_SESSION = "pause_outside_session"
    const val PAUSE_START_AFTER_END = "pause_start_after_end"
    const val PAUSES_OVERLAP = "pauses_overlap"
    const val TURN_OUTSIDE_SESSION = "turn_outside_session"
    const val RATING_OUT_OF_RANGE = "rating_out_of_range"
    const val NEGATIVE_COUNT = "negative_count"
    const val POSITIVE_RATIO = "positive_ratio"

    fun violations(record: SessionRecord): List<String> {
        val out = mutableListOf<String>()
        val start = record.startedAt.epochSeconds
        val end = record.endedAt?.epochSeconds
        if (end != null && start > end) out += START_AFTER_END
        fun inside(t: Timestamp) = t.epochSeconds >= start && (end == null || t.epochSeconds <= end)

        val remarks = when (record) {
            is ActiveSessionRecord -> {
                checkPauses(record.pauses, ::inside, out)
                0
            }
            is EveningRecord -> {
                if (record.turns.any { !inside(it.at) }) out += TURN_OUTSIDE_SESSION
                val rating = record.rating
                if (rating is DayRating.Value && rating.v !in 1..5) out += RATING_OUT_OF_RANGE
                record.remarkCount
            }
        }
        if (record.positiveCount < 0 || remarks < 0) out += NEGATIVE_COUNT
        if (record.positiveCount.toLong() < 4L * remarks) out += POSITIVE_RATIO
        return out
    }

    private fun checkPauses(pauses: List<PausePeriod>, inside: (Timestamp) -> Boolean, out: MutableList<String>) {
        if (pauses.any { !inside(it.start) || (it.end != null && !inside(it.end)) }) out += PAUSE_OUTSIDE_SESSION
        if (pauses.any { it.end != null && it.start.epochSeconds > it.end.epochSeconds }) out += PAUSE_START_AFTER_END
        // Паузы упорядочены и не пересекаются; незакрытой может быть только последняя.
        val overlap = pauses.zipWithNext().any { (a, b) ->
            a.end == null || a.end.epochSeconds > b.start.epochSeconds
        }
        if (overlap) out += PAUSES_OVERLAP
    }
}
