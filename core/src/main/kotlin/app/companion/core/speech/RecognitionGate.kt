package app.companion.core.speech

/**
 * Интервалы, когда распознавание выключено из-за речи Voice_Output (8.2):
 * от начала произнесения до окончания плюс [DEFAULT_TAIL_MS]. Пересекающиеся и соприкасающиеся интервалы сливаются.
 * Время в миллисекундах.
 */
object RecognitionGate {
    const val DEFAULT_TAIL_MS = 500L

    fun mutedIntervals(speaking: List<ClosedRange<Long>>, tailMs: Long = DEFAULT_TAIL_MS): List<LongRange> {
        require(tailMs >= 0) { "tailMs must be >= 0" }
        val sorted = speaking
            .map { it.start..maxOf(it.start, it.endInclusive) + tailMs }
            .sortedBy { it.first }
        val merged = ArrayList<LongRange>(sorted.size)
        for (r in sorted) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last) {
                merged[merged.size - 1] = last.first..maxOf(last.last, r.last)
            } else {
                merged += r
            }
        }
        return merged
    }

    /** Выключено ли распознавание в момент [t] при уже вычисленных интервалах [muted]. */
    fun isMuted(muted: List<LongRange>, t: Long): Boolean = muted.any { t in it }

    /** Выключено ли распознавание в момент [t] при интервалах речи [speaking]. */
    fun isMuted(speaking: List<ClosedRange<Long>>, t: Long, tailMs: Long = DEFAULT_TAIL_MS): Boolean =
        isMuted(mutedIntervals(speaking, tailMs), t)
}
