package app.companion.core.plan

import app.companion.core.escalation.ContactRole
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecommendationRecord
import app.companion.core.time.Timestamp
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Что показать на главном экране (13.5, 13.9). [recommendations] — без отмеченных «не подходит»,
 * в сохранённом порядке; при пустом списке экран показывает «Рекомендаций на сегодня нет».
 */
data class HomePlanView(
    val recommendations: List<RecommendationRecord>,
    val callRole: ContactRole,
    val avoid: List<String>,
) {
    val noRecommendations: Boolean get() = recommendations.isEmpty()
}

class HomePlanSelector {

    /**
     * План вечернего диалога [lastEvening] виден в календарный день, следующий за днём начала диалога
     * (по местному времени [now]), с 00:00 до 23:59 включительно, пока не завершён следующий вечерний
     * диалог ([nextEveningFinished]).
     */
    fun visible(lastEvening: EveningRecord?, now: Timestamp, nextEveningFinished: Boolean): HomePlanView? {
        val plan = lastEvening?.plan ?: return null
        if (nextEveningFinished) return null
        if (localDate(now) != localDate(lastEvening.startedAt, now).plusDays(1)) return null
        return HomePlanView(
            recommendations = plan.recommendations.filter { it.notSuitableAt == null },
            callRole = plan.callRole,
            avoid = plan.avoid,
        )
    }

    private fun localDate(t: Timestamp): LocalDate = ZonedDateTime.ofInstant(t.toInstant(), t.zone()).toLocalDate()

    /** Дата диалога в часовом поясе устройства на момент [now]. */
    private fun localDate(t: Timestamp, now: Timestamp): LocalDate =
        ZonedDateTime.ofInstant(t.toInstant(), now.zone()).toLocalDate()
}
