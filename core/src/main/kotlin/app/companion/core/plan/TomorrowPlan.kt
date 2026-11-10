package app.companion.core.plan

import app.companion.core.escalation.ContactRole
import app.companion.core.lang.TextNormalizer
import app.companion.core.model.Language
import app.companion.core.model.ScenarioId
import app.companion.core.record.RecommendationRecord
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TomorrowPlanRecord
import java.security.MessageDigest

/** Рекомендация Плана_на_завтра. [id] стабилен между днями: тот же язык и текст дают тот же id (13.6). */
data class Recommendation(val id: String, val text: String, val scenarioId: ScenarioId?) {
    companion object {
        fun of(text: String, language: Language, scenarioId: ScenarioId?): Recommendation =
            Recommendation(idOf(text, language), text, scenarioId)

        /**
         * SHA-256 (hex) от тега языка и нормализованного текста. Нормализация: токены [TextNormalizer]
         * через пробел, поэтому регистр, знаки препинания и лишние пробелы на id не влияют.
         */
        fun idOf(text: String, language: Language): String {
            val normalized = TextNormalizer.tokens(text).joinToString(" ")
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest("${language.tag}\n$normalized".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * План_на_завтра (13.1): 0–3 Рекомендации (0 только при 13.9), контакт «кому позвонить»
 * (Куратор или Доверенное_лицо) и 0–3 пункта «чего избегать».
 */
data class TomorrowPlan(
    val recommendations: List<Recommendation>,
    val callRole: ContactRole,
    val avoid: List<String>,
    val source: TextSourceEvening,
) {
    init {
        require(recommendations.size <= MAX_RECOMMENDATIONS) { "at most $MAX_RECOMMENDATIONS recommendations" }
        require(callRole in CALL_ROLES) { "callRole must be CURATOR or TRUSTED_PERSON" }
        require(avoid.size <= MAX_AVOID) { "at most $MAX_AVOID avoid items" }
    }

    /** Запись для Session_Store (13.4): порядок Рекомендаций сохраняется, отметок ещё нет. */
    fun toRecord(): TomorrowPlanRecord = TomorrowPlanRecord(
        recommendations = recommendations.map { RecommendationRecord(it.id, it.text, notSuitableAt = null, doneAt = null) },
        callRole = callRole,
        avoid = avoid,
        source = source,
    )

    companion object {
        const val MAX_RECOMMENDATIONS = 3
        const val MAX_AVOID = 3
        val CALL_ROLES: Set<ContactRole> = setOf(ContactRole.CURATOR, ContactRole.TRUSTED_PERSON)
    }
}

/** Итог составления плана Базового_режима. */
sealed interface PlanOutcome {
    val plan: TomorrowPlan

    data class Plan(override val plan: TomorrowPlan) : PlanOutcome

    /**
     * 13.9: все подходящие Рекомендации исключены. [plan] без Рекомендаций, но с контактом и пунктами
     * «чего избегать»; главный экран показывает «Рекомендаций на сегодня нет».
     */
    data class NoRecommendations(override val plan: TomorrowPlan) : PlanOutcome {
        init { require(plan.recommendations.isEmpty()) }
    }
}
