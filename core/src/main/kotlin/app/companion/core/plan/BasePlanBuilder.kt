package app.companion.core.plan

import app.companion.core.escalation.ContactRole
import app.companion.core.history.Pattern
import app.companion.core.model.DialogueContext
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.model.ScenarioId
import app.companion.core.record.TextSourceEvening
import app.companion.core.risk.Match
import java.time.Instant
import java.util.Locale

/**
 * План_на_завтра Базового_режима (13.2, 13.8, 13.9). Чистая функция входных данных.
 *
 * Кандидаты — различные Сценарии дня с Уровнем выше зелёного (Уровень Сценария — наибольший из его
 * срабатываний). Порядок: есть паттерн (20.4) → Уровень по убыванию → id. Рекомендация —
 * "{safeAction} ({название сценария в нижнем регистре})"; исключённые отметкой «не подходит»
 * пропускаются; не более 3. «Чего избегать» — Безопасные_бездействия тех же Сценариев.
 */
class BasePlanBuilder {

    fun build(
        fired: List<Match>,
        patterns: List<Pattern>,
        excluded: PlanExclusions,
        callRole: ContactRole,
        ctx: DialogueContext,
        now: Instant,
    ): PlanOutcome = build(fired, patterns.map { it.scenarioId }.toSet(), excluded, callRole, ctx, now)

    fun build(
        fired: List<Match>,
        patterns: Set<ScenarioId>,
        excluded: PlanExclusions,
        callRole: ContactRole,
        ctx: DialogueContext,
        now: Instant,
    ): PlanOutcome {
        val candidates = fired.filter { it.level > Level.GREEN }
            .groupBy { it.scenario.id }
            .map { (_, ms) -> ms.maxBy { it.level }.let { it.scenario to it.level } }
            .sortedWith(
                compareByDescending<Pair<Scenario, Level>> { it.first.id in patterns }
                    .thenByDescending { it.second }
                    .thenBy { it.first.id.value },
            )
            .map { it.first }

        if (candidates.isEmpty()) {
            val general = Recommendation.of(
                ctx.pack.templates.text(GENERAL_KEY, ctx.addressForm), ctx.language, scenarioId = null,
            )
            return outcome(listOf(general).filterNot { excluded.isExcluded(it.id, now) }, emptyList(), callRole)
        }

        val chosen = candidates
            .map { it to recommendation(it, ctx) }
            .filterNot { (_, rec) -> excluded.isExcluded(rec.id, now) }
            .distinctBy { (_, rec) -> rec.id }
            .take(TomorrowPlan.MAX_RECOMMENDATIONS)
        val avoidFrom = chosen.map { it.first }.ifEmpty { candidates.take(TomorrowPlan.MAX_AVOID) }
        val avoid = avoidFrom.mapNotNull { it.safeInaction[ctx.language] }.distinct().take(TomorrowPlan.MAX_AVOID)
        return outcome(chosen.map { it.second }, avoid, callRole)
    }

    private fun outcome(recs: List<Recommendation>, avoid: List<String>, callRole: ContactRole): PlanOutcome {
        val plan = TomorrowPlan(recs, callRole, avoid, TextSourceEvening.BASE_MODE)
        return if (recs.isEmpty()) PlanOutcome.NoRecommendations(plan) else PlanOutcome.Plan(plan)
    }

    private fun recommendation(s: Scenario, ctx: DialogueContext): Recommendation {
        val action = s.safeAction[ctx.language].orEmpty()
        val name = s.name[ctx.language].orEmpty().lowercase(Locale.forLanguageTag(ctx.language.tag))
        return Recommendation.of("$action ($name)", ctx.language, s.id)
    }

    companion object {
        const val GENERAL_KEY = "generalRecommendation"
    }
}
