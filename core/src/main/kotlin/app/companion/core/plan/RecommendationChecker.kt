package app.companion.core.plan

import app.companion.core.filter.FilterInput
import app.companion.core.filter.FilterResult
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.filter.TextType
import app.companion.core.llm.PlanReply
import app.companion.core.llm.PlannedRecommendation
import app.companion.core.model.DialogueContext
import app.companion.core.model.Scenario

/**
 * Проверка Рекомендаций (13.3): одно действие, 1–30 слов, начало с глагола из `imperativeStarts`,
 * название ситуации, если за сутки сработал Сценарий выше зелёного, и Response_Filter (17).
 */
class RecommendationChecker(private val format: FormatChecker, private val filter: ResponseFilter) {

    /**
     * [firedNonGreen] — Сценарии с Уровнем выше зелёного, сработавшие за текущие сутки. Если
     * [PlannedRecommendation.scenarioId] указывает на один из них, нужно назвать именно его,
     * иначе достаточно названия любого из них.
     */
    fun check(rec: PlannedRecommendation, ctx: DialogueContext, firedNonGreen: List<Scenario>): Boolean {
        val terms = situationTerms(rec, ctx, firedNonGreen)
        if (!format.checkRecommendation(rec.text, ctx.language, terms).ok) return false
        return passesFilter(rec.text, ctx, TextType.RECOMMENDATION)
    }

    /** Весь План_на_завтра от LLM_Client (13.1, 13.3); `false` — заменить планом Базового_режима. */
    fun checkPlan(reply: PlanReply, ctx: DialogueContext, firedNonGreen: List<Scenario>): Boolean =
        reply.recommendations.size in 1..TomorrowPlan.MAX_RECOMMENDATIONS &&
            reply.callRole in TomorrowPlan.CALL_ROLES &&
            reply.avoid.size <= TomorrowPlan.MAX_AVOID &&
            reply.recommendations.all { check(it, ctx, firedNonGreen) } &&
            reply.avoid.all { passesFilter(it, ctx, TextType.RECOMMENDATION) }

    private fun situationTerms(rec: PlannedRecommendation, ctx: DialogueContext, fired: List<Scenario>): List<String>? {
        if (fired.isEmpty()) return null
        val target = fired.filter { it.id.value == rec.scenarioId }.ifEmpty { fired }
        return target.mapNotNull { it.name[ctx.language] }
    }

    private fun passesFilter(text: String, ctx: DialogueContext, type: TextType): Boolean =
        filter.check(FilterInput(text, type, ctx.language, fromLlm = true, requireAssumptionMarker = false)) == FilterResult.Pass
}
