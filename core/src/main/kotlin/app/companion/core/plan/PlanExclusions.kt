package app.companion.core.plan

import app.companion.core.record.EveningRecord
import java.time.Duration
import java.time.Instant

/**
 * Отметки «не подходит» (13.6): id Рекомендации → момент отметки. Рекомендация исключена,
 * пока с момента отметки прошло меньше 168 часов: `mark <= now < mark + 168 ч`.
 */
data class PlanExclusions(val notSuitable: Map<String, Instant>) {

    fun isExcluded(recId: String, now: Instant): Boolean {
        val mark = notSuitable[recId] ?: return false
        return !now.isBefore(mark) && now.isBefore(mark.plus(WINDOW))
    }

    /** Новая отметка; более поздняя отметка того же id заменяет раннюю. */
    fun mark(recId: String, at: Instant): PlanExclusions {
        val prev = notSuitable[recId]
        return if (prev != null && prev.isAfter(at)) this else PlanExclusions(notSuitable + (recId to at))
    }

    companion object {
        val WINDOW: Duration = Duration.ofHours(168)
        val NONE = PlanExclusions(emptyMap())

        /** Отметки из Записей вечерних диалогов; для одного id берётся самая поздняя. */
        fun fromRecords(evenings: List<EveningRecord>): PlanExclusions {
            val map = HashMap<String, Instant>()
            for (e in evenings) for (r in e.plan?.recommendations.orEmpty()) {
                val at = r.notSuitableAt?.toInstant() ?: continue
                map.merge(r.id, at) { a, b -> maxOf(a, b) }
            }
            return PlanExclusions(map)
        }
    }
}
