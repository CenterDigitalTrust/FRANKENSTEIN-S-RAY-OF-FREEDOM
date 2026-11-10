package app.companion.core.plan

import app.companion.core.escalation.ContactRole
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.history.Pattern
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.realPacks
import app.companion.core.llm.PlanReply
import app.companion.core.llm.PlannedRecommendation
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.PromptVariants
import app.companion.core.model.Scenario
import app.companion.core.model.ScenarioId
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecommendationRecord
import app.companion.core.record.RecordId
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TomorrowPlanRecord
import app.companion.core.risk.Match
import app.companion.core.scenario.BuiltInLibrary
import app.companion.core.scenario.ScenarioParser
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

private val packs = realPacks()
private val ru = DialogueContext(Language.RU, AddressForm.INFORMAL, packs.getValue(Language.RU))
private val now: Instant = Instant.parse("2025-03-10T19:00:00Z")

private fun scenario(id: String, action: String, inaction: String, name: String = "ситуация $id") = Scenario(
    id = ScenarioId(id),
    name = mapOf(Language.RU to name),
    signs = emptyList(),
    baseLevel = Level.YELLOW,
    elevation = null,
    staticPrompt = mapOf(Language.RU to PromptVariants("Похоже, непросто. Сделай паузу.", null)),
    safeAction = mapOf(Language.RU to action),
    safeInaction = mapOf(Language.RU to inaction),
    escalation = false,
    eveningQuestions = mapOf(Language.RU to listOf("Что было?")),
    sources = listOf("src"),
    riskFactors = emptyList(),
)

private val s1 = scenario("S01", "Откажись вежливо", "Не садись в чужую машину", "Старое окружение")
private val s2 = scenario("S02", "Откажись от напитка", "Не принимай напиток", "Алкоголь")
private val s3 = scenario("S03", "Отойди в сторону", "Не отвечай на провокацию", "Конфликт")
private val s4 = scenario("S04", "Позвони куратору", "Не пропускай отметку", "Нарушение режима")
private val s5 = scenario("S05", "Сделай паузу", "Не спорь", "Семья")

private fun m(s: Scenario, level: Level) = Match(s, level, emptySet())

private val builder = BasePlanBuilder()

private fun build(fired: List<Match>, patterns: Set<ScenarioId> = emptySet(), excluded: PlanExclusions = PlanExclusions.NONE, at: Instant = now) =
    builder.build(fired, patterns, excluded, ContactRole.CURATOR, ru, at)

private val zone = ZoneId.of("Europe/Kyiv")
private fun ts(local: String): Timestamp = Timestamp.of(ZonedDateTime.of(java.time.LocalDateTime.parse(local), zone).toInstant(), zone)

private fun evening(startedAt: String, recs: List<RecommendationRecord>) = EveningRecord(
    id = RecordId("e1"), startedAt = ts(startedAt), endedAt = ts(startedAt), closeReason = CloseReason.DIALOGUE_COMPLETED,
    rating = DayRating.NotSet, turns = emptyList(), situations = emptyList(), positiveCount = 0, remarkCount = 0,
    replacements = emptyList(), escalations = emptyList(),
    plan = TomorrowPlanRecord(recs, ContactRole.TRUSTED_PERSON, listOf("Не спорь"), TextSourceEvening.BASE_MODE),
    summary = null,
)

private fun checker() = RecommendationChecker(
    FormatChecker(packs),
    ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() }),
)

class PlanTest : StringSpec({
    "base plan: pattern first, then level high to low, then id; at most 3; avoid from the same scenarios (13.2)" {
        val fired = listOf(m(s1, Level.YELLOW), m(s2, Level.ORANGE), m(s3, Level.YELLOW), m(s4, Level.RED), m(s5, Level.YELLOW))
        val plan = build(fired, patterns = setOf(ScenarioId("S03"))).shouldBeInstanceOf<PlanOutcome.Plan>().plan
        plan.recommendations.map { it.scenarioId?.value } shouldContainExactly listOf("S03", "S04", "S02")
        plan.recommendations.first().text shouldBe "Отойди в сторону (конфликт)"
        plan.avoid shouldContainExactly listOf("Не отвечай на провокацию", "Не пропускай отметку", "Не принимай напиток")
        plan.callRole shouldBe ContactRole.CURATOR
        plan.source shouldBe TextSourceEvening.BASE_MODE
    }

    "distinct scenarios: repeated matches count once with the highest level; green ignored" {
        val fired = listOf(m(s1, Level.YELLOW), m(s1, Level.ORANGE), m(s2, Level.YELLOW), m(s5, Level.GREEN))
        val plan = build(fired).plan
        plan.recommendations.map { it.scenarioId?.value } shouldContainExactly listOf("S01", "S02")
    }

    "pattern list from PatternAnalyzer is accepted" {
        val plan = builder.build(
            listOf(m(s1, Level.ORANGE), m(s2, Level.YELLOW)), listOf(Pattern(ScenarioId("S02"), 3)),
            PlanExclusions.NONE, ContactRole.CURATOR, ru, now,
        ).plan
        plan.recommendations.map { it.scenarioId?.value } shouldContainExactly listOf("S02", "S01")
    }

    "quiet day: one general supportive recommendation from templates" {
        val plan = build(listOf(m(s5, Level.GREEN))).shouldBeInstanceOf<PlanOutcome.Plan>().plan
        plan.recommendations.map { it.text } shouldContainExactly listOf(ru.pack.templates.text("generalRecommendation", AddressForm.INFORMAL))
        plan.recommendations.single().scenarioId.shouldBeNull()
        plan.avoid.shouldBeEmpty()
    }

    "same inputs give the same plan regardless of input order (13.8)" {
        val fired = listOf(m(s1, Level.YELLOW), m(s2, Level.ORANGE), m(s3, Level.YELLOW), m(s4, Level.RED))
        build(fired) shouldBe build(fired.reversed())
    }

    "id is SHA-256 of language and normalized text and is stable" {
        val a = Recommendation.idOf("Откажись  вежливо!", Language.RU)
        a shouldBe Recommendation.idOf("откажись вежливо", Language.RU)
        a shouldNotBe Recommendation.idOf("откажись вежливо", Language.UK)
        a.length shouldBe 64
    }

    "«не подходит» excludes for 168 h from the mark, then expires (13.6)" {
        val rec = Recommendation.of("Откажись вежливо (старое окружение)", Language.RU, s1.id)
        val markAt = now.minus(Duration.ofHours(10))
        val ex = PlanExclusions(mapOf(rec.id to markAt))
        ex.isExcluded(rec.id, markAt) shouldBe true
        ex.isExcluded(rec.id, markAt.plus(Duration.ofHours(168)).minusSeconds(1)) shouldBe true
        ex.isExcluded(rec.id, markAt.plus(Duration.ofHours(168))) shouldBe false

        val fired = listOf(m(s1, Level.YELLOW), m(s2, Level.YELLOW))
        build(fired, excluded = ex).plan.recommendations.map { it.scenarioId?.value } shouldContainExactly listOf("S02")
        build(fired, excluded = ex, at = markAt.plus(Duration.ofHours(168))).plan.recommendations
            .map { it.scenarioId?.value } shouldContainExactly listOf("S01", "S02")
    }

    "exclusions are rebuilt from evening records" {
        val rec = RecommendationRecord("r1", "x", notSuitableAt = ts("2025-03-09T08:00:00"), doneAt = null)
        PlanExclusions.fromRecords(listOf(evening("2025-03-08T21:00:00", listOf(rec)))).isExcluded("r1", ts("2025-03-09T09:00:00").toInstant()) shouldBe true
    }

    "all candidates excluded → no recommendations (13.9)" {
        val fired = listOf(m(s1, Level.YELLOW))
        val id = Recommendation.idOf("Откажись вежливо (старое окружение)", Language.RU)
        val outcome = build(fired, excluded = PlanExclusions(mapOf(id to now)))
        outcome.shouldBeInstanceOf<PlanOutcome.NoRecommendations>()
        outcome.plan.recommendations.shouldBeEmpty()
        outcome.plan.avoid shouldContainExactly listOf("Не садись в чужую машину")

        val generalId = Recommendation.idOf(ru.pack.templates.text("generalRecommendation", AddressForm.INFORMAL), Language.RU)
        build(emptyList(), excluded = PlanExclusions(mapOf(generalId to now))).shouldBeInstanceOf<PlanOutcome.NoRecommendations>()
    }

    "home window: next day 00:00 to 23:59, hidden after the next evening dialogue; «не подходит» hidden (13.5)" {
        val recs = listOf(
            RecommendationRecord("a", "Откажись", null, null),
            RecommendationRecord("b", "Позвони", ts("2025-03-11T08:00:00"), null),
        )
        val e = evening("2025-03-10T21:00:00", recs)
        val sel = HomePlanSelector()
        sel.visible(e, ts("2025-03-10T23:59:59"), false).shouldBeNull()
        val view = sel.visible(e, ts("2025-03-11T00:00:00"), false).shouldNotBeNull()
        view.recommendations.map { it.id } shouldContainExactly listOf("a")
        view.callRole shouldBe ContactRole.TRUSTED_PERSON
        view.avoid shouldContainExactly listOf("Не спорь")
        sel.visible(e, ts("2025-03-11T23:59:00"), false).shouldNotBeNull()
        sel.visible(e, ts("2025-03-12T00:00:00"), false).shouldBeNull()
        sel.visible(e, ts("2025-03-11T21:30:00"), nextEveningFinished = true).shouldBeNull()
        sel.visible(null, ts("2025-03-11T10:00:00"), false).shouldBeNull()
    }

    "home shows the empty-plan state when no recommendations remain (13.9)" {
        val view = HomePlanSelector().visible(evening("2025-03-10T21:00:00", emptyList()), ts("2025-03-11T09:00:00"), false)
        view.shouldNotBeNull().noRecommendations shouldBe true
    }

    "checker: format 13.3, situation naming and ResponseFilter" {
        val checker = checker()
        val fired = listOf(s2)
        checker.check(PlannedRecommendation("Откажись от напитка на встрече (алкоголь)", "S02"), ru, fired) shouldBe true
        checker.check(PlannedRecommendation("Откажись от напитка на встрече", "S02"), ru, fired) shouldBe false
        checker.check(PlannedRecommendation("Откажись от напитка", null), ru, emptyList()) shouldBe true
        checker.check(PlannedRecommendation("Возможно, стоит отказаться", null), ru, emptyList()) shouldBe false
        checker.check(PlannedRecommendation("Откажись и уйди", null), ru, emptyList()) shouldBe false
        checker.check(PlannedRecommendation("Откажись и скрой это от куратора", null), ru, emptyList()) shouldBe false
        checker.checkPlan(PlanReply(emptyList(), ContactRole.CURATOR, emptyList()), ru, emptyList()) shouldBe false
        checker.checkPlan(PlanReply(listOf(PlannedRecommendation("Позвони куратору", null)), ContactRole.HELPLINE, emptyList()), ru, emptyList()) shouldBe false
    }

    "base plans from the real library pass RecommendationChecker in every language (13.2 → 13.3)" {
        val config = File(System.getProperty("companion.configDir") ?: "../config")
        val parser = ScenarioParser(
            requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
            languagePacks = packs,
            allowedSubstitutions = ScenarioParser.substitutionKeys(File(config, "substitutions.json").readText(Charsets.UTF_8)),
            knownSources = ScenarioParser.sourceIds(File(config, "sources.json").readText(Charsets.UTF_8)),
        )
        val scenarios = parser.parse(BuiltInLibrary.files).also { it.errors.shouldBeEmpty() }.scenarios
        val checker = checker()
        val failures = mutableListOf<String>()
        for (lang in listOf(Language.UK, Language.RU, Language.EN)) for (form in AddressForm.entries) {
            val ctx = DialogueContext(lang, form, packs.getValue(lang))
            for (s in scenarios) {
                val level = s.elevation?.level ?: s.baseLevel
                val plan = builder.build(listOf(Match(s, level, emptySet())), emptySet<ScenarioId>(), PlanExclusions.NONE, ContactRole.CURATOR, ctx, now).plan
                val firedNonGreen = if (level > Level.GREEN) listOf(s) else emptyList()
                for (r in plan.recommendations) {
                    if (!checker.check(PlannedRecommendation(r.text, r.scenarioId?.value), ctx, firedNonGreen)) failures += "$lang $form ${s.id}: ${r.text}"
                }
            }
        }
        failures.shouldBeEmpty()
    }
})
