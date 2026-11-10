package app.companion.core.evening

import app.companion.core.FakeClock
import app.companion.core.FakeLlmClient
import app.companion.core.LlmBehavior
import app.companion.core.escalation.ContactRole
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.filter.TextType
import app.companion.core.history.Pattern
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.realPacks
import app.companion.core.llm.DisabledLlmClient
import app.companion.core.llm.EveningTurnReply
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.llm.LlmTask
import app.companion.core.llm.PlanReply
import app.companion.core.llm.PlannedRecommendation
import app.companion.core.llm.TurnKind
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.model.ScenarioId
import app.companion.core.plan.BasePlanBuilder
import app.companion.core.plan.PlanExclusions
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordId
import app.companion.core.record.SessionRecord
import app.companion.core.record.Speaker
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TriggerEntry
import app.companion.core.record.TriggerOutcome
import app.companion.core.record.TurnType
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.risk.TextSource
import app.companion.core.scenario.BuiltInLibrary
import app.companion.core.scenario.ScenarioLibraryLoader
import app.companion.core.scenario.ScenarioParser
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.realSignConfig
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest
import java.io.File
import java.time.Instant
import java.time.ZoneId

private val configDir = File(System.getProperty("companion.configDir") ?: "../config")
private val packs = realPacks()
private val library = ScenarioLibraryLoader(
    ScenarioParser(
        requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
        languagePacks = packs,
        allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
        knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
    ),
).load { BuiltInLibrary.files }
private val filter = ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() })
private val ru = DialogueContext(Language.RU, AddressForm.INFORMAL, packs.getValue(Language.RU))
private val ruPack = packs.getValue(Language.RU)
private val KYIV = ZoneId.of("Europe/Kyiv")

private fun tpl(key: String) = ruPack.templates.text(key, AddressForm.INFORMAL)
private fun ts(iso: String) = Timestamp.of(Instant.parse(iso), KYIV)
private fun scenario(id: String): Scenario = library.byId(ScenarioId(id))!!

private fun item(s: Scenario, level: Level, iso: String) = AgendaItem(
    s.id, s.name.getValue(Language.RU), level, s.signs.take(1).map { it.label.getValue(Language.RU) }, ts(iso), level == Level.GREEN,
)

/** S14 зелёный в 10:00 и S02 жёлтый в 14:05 по Киеву. */
private val agenda = listOf(
    item(scenario("S14"), Level.GREEN, "2024-01-01T08:00:00Z"),
    item(scenario("S02"), Level.YELLOW, "2024-01-01T12:05:00Z"),
)

private fun input(
    llm: Boolean,
    items: List<AgendaItem> = agenda,
    patterns: List<Pattern> = emptyList(),
    today: List<SessionRecord> = emptyList(),
) = EveningInput(RecordId("evening-1"), today, items, patterns, "", emptyList(), PlanExclusions.NONE, llm)

private const val TURN_TEXT = "Похоже, это было непросто."

private class Harness(llm: LlmClient) {
    val clock = FakeClock(Instant.parse("2024-01-01T19:00:00Z"))
    val machine = EveningDialogueMachine(
        library, ru, llm, filter, FormatChecker(packs), LegalRouter(packs), DangerSignalDetector(packs), WhyExplainer(),
        SituationAdvisor(KeywordSignSource(realSignConfig()), ScenarioMatcher(library)), BasePlanBuilder(),
        LlmRequestBuilder(packs), clock,
    )
    val all = mutableListOf<DialogueEffect>()

    suspend fun start(input: EveningInput) = machine.start(input).also { all += it; clock.advanceSeconds(5) }
    suspend fun send(i: DialogueInput) = machine.handle(i).also { all += it; clock.advanceSeconds(5) }
    suspend fun say(text: String) = send(DialogueInput.UserText(text))

    val saved: DialogueEffect.SaveRecord get() = all.filterIsInstance<DialogueEffect.SaveRecord>().single()
    val record: EveningRecord get() = saved.record

    /** Оценка, два ответа этапа 2, четыре вопроса по S02 и описание ситуации. */
    suspend fun toStage4() {
        send(DialogueInput.Rating("4"))
        say("Я спокойно провёл утро")
        say("Семья")
        repeat(4) { say("Был в кафе с друзьями") }
        say("Друг сказал: давай выпьем, и я не знал, что делать.")
        machine.state.stage shouldBe Stage.QUESTIONS
    }
}

private fun texts(effects: List<DialogueEffect>) = effects.filterIsInstance<DialogueEffect.ShowAgentTurn>().map { it.turn.text!! }
private fun turns(effects: List<DialogueEffect>) = effects.filterIsInstance<DialogueEffect.ShowAgentTurn>()

class EveningDialogueMachineTest : StringSpec({

    "base mode: full pass through stages 1-6 with a complete record" {
        runTest {
            val h = Harness(DisabledLlmClient())
            val e0 = h.start(input(llm = false, patterns = listOf(Pattern(ScenarioId("S02"), 3))))
            e0 shouldContain DialogueEffect.ShowBaseModeLabel("базовый режим")
            e0 shouldContain DialogueEffect.ShowRatingButtons
            texts(e0) shouldContain tpl("rateDay")
            h.machine.state.awaiting shouldBe QuestionKind.RATING

            h.toStage4()
            h.say("Как мне завтра провести вечер?").let { texts(it) shouldContainExactly listOf(tpl("noAnswer")) }
            val e5 = h.send(DialogueInput.Skip)
            val plan = e5.filterIsInstance<DialogueEffect.SavePlan>().single().plan
            plan.source shouldBe TextSourceEvening.BASE_MODE
            plan.recommendations.single().scenarioId shouldBe ScenarioId("S02")
            e5.filterIsInstance<DialogueEffect.AskSignature>().single().summary.rating shouldBe DayRating.Value(4)
            h.machine.state.awaitingSignature shouldBe true
            h.send(DialogueInput.SignChoice(true))

            h.all.filterIsInstance<DialogueEffect.StageStarted>().map { it.stage } shouldContainExactly Stage.entries
            val agent = turns(h.all)
            // Сначала успехи (12.4), затем трудности.
            val successIdx = agent.indexOfFirst { it.turn.type == TurnType.POSITIVE && "Вот что сегодня получилось" in it.turn.text!! }
            val firstDifficult = agent.indexOfFirst { it.stage == Stage.DIFFICULT }
            (successIdx in 0 until firstDifficult) shouldBe true
            agent.filter { it.stage == Stage.WENT_WELL || it.stage == Stage.DIFFICULT }.map { it.turn.text } shouldContain "Что для тебя сейчас важно?"
            // Паттерн в предположительной форме (20.4) и вопросы по срабатыванию с названием и ЧЧ:ММ (12.5).
            agent.single { it.stage == Stage.DIFFICULT && "повторяется" in it.turn.text!! }.turn.text!! shouldContain "Похоже"
            val incidentQuestions = agent.filter { it.stage == Stage.DIFFICULT && it.awaitsReply }.dropLast(1)
            incidentQuestions.size shouldBe 4
            incidentQuestions.forEach { it.turn.text!! shouldContain "«Алкоголь», 14:05." }
            // Совет Базового_режима по описанию содержит безопасное действие S02 (12.7).
            val s02 = scenario("S02")
            agent.any { SituationAdvisor.inline(s02.safeAction.getValue(Language.RU)) in it.turn.text!! } shouldBe true

            val saved = h.saved
            saved.signSummary shouldBe true
            val r = saved.record
            r.closeReason shouldBe CloseReason.DIALOGUE_COMPLETED
            r.rating shouldBe DayRating.Value(4)
            r.situations.single().source shouldBe TextSourceEvening.BASE_MODE
            r.plan!!.source shouldBe TextSourceEvening.BASE_MODE
            r.summary!!.unsigned shouldBe true
            r.summary!!.summary.difficult shouldContainExactly listOf("«Алкоголь» 14:05")
            r.turns.zipWithNext().all { (a, b) -> a.at.epochSeconds <= b.at.epochSeconds } shouldBe true
            r.turns.count { it.speaker == Speaker.USER } shouldBe 10
            r.turns.filter { it.skipped }.size shouldBe 1
            (r.positiveCount >= FeedbackBalance.RATIO * r.remarkCount) shouldBe true
            r.positiveCount shouldBe 1
        }
    }

    "invalid rating 7 repeats the request once with buttons" {
        runTest {
            val h = Harness(DisabledLlmClient())
            h.start(input(llm = false))
            val e = h.send(DialogueInput.Rating("7"))
            texts(e) shouldContainExactly listOf(tpl("rateDayRepeat"))
            e shouldContain DialogueEffect.ShowRatingButtons
            h.machine.state.stage shouldBe Stage.RATING
            h.send(DialogueInput.Rating("3"))
            h.machine.state.stage shouldBe Stage.WENT_WELL
            h.send(DialogueInput.Finish)
            h.record.rating shouldBe DayRating.Value(3)
        }
    }

    "a second invalid rating moves on with rating not set" {
        runTest {
            val h = Harness(DisabledLlmClient())
            h.start(input(llm = false))
            h.send(DialogueInput.Rating("7"))
            h.send(DialogueInput.UserText("десять"))
            h.machine.state.stage shouldBe Stage.WENT_WELL
            h.send(DialogueInput.Finish)
            h.record.rating shouldBe DayRating.NotSet
        }
    }

    "skip marks the question as skipped and goes to the next one" {
        runTest {
            val h = Harness(DisabledLlmClient())
            h.start(input(llm = false))
            h.send(DialogueInput.Rating("4"))
            h.machine.state.awaiting shouldBe QuestionKind.WENT_WELL
            val e = h.send(DialogueInput.Skip)
            texts(e) shouldContain "Что для тебя сейчас важно?"
            h.machine.state.awaiting shouldBe QuestionKind.WHAT_MATTERS
            val turn = e.filterIsInstance<DialogueEffect.RecordEventEffect>().map { it.event }
                .filterIsInstance<RecordEvent.Turn>().first().turn
            turn.speaker shouldBe Speaker.USER
            turn.skipped shouldBe true
            turn.text shouldBe null
        }
    }

    "finish at stage 3 saves the part that took place" {
        runTest {
            val h = Harness(DisabledLlmClient())
            h.start(input(llm = false))
            h.send(DialogueInput.Rating("5"))
            h.say("Я спокойно провёл утро")
            h.say("Семья")
            h.machine.state.stage shouldBe Stage.DIFFICULT
            h.say("Был в кафе с друзьями")
            val e = h.send(DialogueInput.Finish)
            val r = e.filterIsInstance<DialogueEffect.SaveRecord>().single().record
            r.closeReason shouldBe CloseReason.DIALOGUE_FINISHED_EARLY
            r.rating shouldBe DayRating.Value(5)
            r.turns.count { it.speaker == Speaker.USER } shouldBe 4
            r.plan shouldBe null
            r.summary shouldBe null
            h.all.filterIsInstance<DialogueEffect.StageStarted>().map { it.stage } shouldNotContain Stage.QUESTIONS
            h.machine.state.finished shouldBe true
            h.send(DialogueInput.UserText("ещё")).shouldBeEmpty()
        }
    }

    "unrecognized reply is reported, the question stays and is not skipped" {
        runTest {
            val h = Harness(DisabledLlmClient())
            h.start(input(llm = false))
            h.send(DialogueInput.Rating("4"))
            val e = h.send(DialogueInput.NotRecognized)
            texts(e) shouldContainExactly listOf(tpl("notRecognized"))
            h.machine.state.awaiting shouldBe QuestionKind.WENT_WELL
            h.say("Утро прошло спокойно")
            h.machine.state.awaiting shouldBe QuestionKind.WHAT_MATTERS
            h.send(DialogueInput.Finish)
            h.record.turns.none { it.skipped } shouldBe true
        }
    }

    "danger phrase in stage 3 escalates S11 red and leaves only support phrases" {
        runTest {
            val h = Harness(DisabledLlmClient())
            h.start(input(llm = false))
            h.send(DialogueInput.Rating("2"))
            h.say("Ничего")
            h.say("Семья")
            h.machine.state.stage shouldBe Stage.DIFFICULT
            val e = h.say("Мне так плохо, не хочу жить")
            e shouldContain DialogueEffect.Escalate(ScenarioId("S11"), Level.RED)
            h.machine.state.interrupted shouldBe true
            val support = ruPack.lists.supportPhrases
            texts(e).forEach { support shouldContain it }
            val after = h.say("ладно") + h.send(DialogueInput.Skip) + h.send(DialogueInput.NotRecognized)
            texts(after).size shouldBe 3
            texts(after).forEach { support shouldContain it }
            after.filterIsInstance<DialogueEffect.StageStarted>().shouldBeEmpty()
            h.send(DialogueInput.Finish)
            h.record.closeReason shouldBe CloseReason.DIALOGUE_FINISHED_EARLY
        }
    }

    "legal question gets the lawyer redirect without an LLM call" {
        runTest {
            val llm = FakeLlmClient(LlmBehavior.Text(TURN_TEXT))
            val h = Harness(llm)
            h.start(input(llm = true))
            h.toStage4()
            val before = llm.payloads.size
            val e = h.say("Скажи, законно ли проверять мой телефон?")
            texts(e) shouldContainExactly listOf("Это лучше уточнить у адвоката.")
            turns(e).single().turn.type shouldBe TurnType.LAWYER_REDIRECT
            llm.payloads.size shouldBe before
        }
    }

    "why question gives an on-device explanation and keeps the current question" {
        runTest {
            val s02 = scenario("S02")
            val trigger = TriggerEntry(
                agenda[1].at, "S02", Level.YELLOW, agenda[1].signLabels, TriggerOutcome.SPOKEN, "x", TextSource.STATIC, null,
            )
            val active = ActiveSessionRecord(
                RecordId("day-1"), ts("2024-01-01T07:00:00Z"), ts("2024-01-01T16:00:00Z"), CloseReason.USER_STOP,
                emptyList(), listOf(trigger), emptyList(), emptyList(), emptyList(), 0,
            )
            val llm = FakeLlmClient(LlmBehavior.Text(TURN_TEXT))
            val h = Harness(llm)
            h.start(input(llm = true, today = listOf(active)))
            h.send(DialogueInput.Rating("3"))
            h.say("Утро")
            h.say("Семья")
            h.machine.state.awaiting shouldBe QuestionKind.INCIDENT_SITUATION
            val before = llm.payloads.size
            val e = h.say("А почему ты так сказал?")
            val text = turns(e).single { it.turn.type == TurnType.WHY_EXPLANATION }.turn.text!!
            text shouldContain "«${s02.name.getValue(Language.RU)}»"
            text shouldContain "жёлтый"
            llm.payloads.size shouldBe before
            h.machine.state.awaiting shouldBe QuestionKind.INCIDENT_SITUATION
        }
    }

    "LLM answer with a forbidden expression is replaced by the neutral fallback" {
        runTest {
            val llm = FakeLlmClient(LlmBehavior.Text(TURN_TEXT))
            val h = Harness(llm)
            h.start(input(llm = true))
            h.toStage4()
            llm.enqueue(LlmBehavior.Forbidden("тебе ничего не будет"))
            val e = h.say("Как мне завтра провести вечер?")
            texts(e) shouldContainExactly listOf(ruPack.fallbacks.text(TextType.ANSWER, AddressForm.INFORMAL))
            val replacement = e.filterIsInstance<DialogueEffect.RecordEventEffect>().map { it.event }
                .filterIsInstance<RecordEvent.Replacement>().single().event
            replacement.textType shouldBe TextType.ANSWER
            replacement.category shouldBe "LEGAL_GUARANTEE"
            h.machine.state.baseMode shouldBe false
        }
    }

    "LLM plan failing the check is replaced by the base plan; a valid LLM plan is kept" {
        runTest {
            val llm = FakeLlmClient(LlmBehavior.Text(TURN_TEXT))
            val h = Harness(llm)
            h.start(input(llm = true))
            h.toStage4()
            val e = h.send(DialogueInput.Skip)
            llm.payloads.last().task shouldBe LlmTask.PLAN_TOMORROW
            e.filterIsInstance<DialogueEffect.SavePlan>().single().plan.source shouldBe TextSourceEvening.BASE_MODE
            e.filterIsInstance<DialogueEffect.RecordEventEffect>().map { it.event }
                .filterIsInstance<RecordEvent.Replacement>().single().event.category shouldBe EveningDialogueMachine.PLAN_REJECTED
            h.send(DialogueInput.SignChoice(null))
            h.saved.signSummary shouldBe false
            h.record.summary!!.unsigned shouldBe true
            h.record.plan!!.source shouldBe TextSourceEvening.BASE_MODE
            // Совет LLM без безопасного действия заменён советом Базового_режима (12.6, 12.7).
            h.record.situations.single().source shouldBe TextSourceEvening.BASE_MODE
            h.record.replacements.map { it.category } shouldContain EveningDialogueMachine.MISSING_SAFE_ACTION

            val llm2 = FakeLlmClient(LlmBehavior.Text(TURN_TEXT))
            val h2 = Harness(llm2)
            h2.start(input(llm = true))
            h2.toStage4()
            val good = PlanReply(
                listOf(PlannedRecommendation("Откажись от напитка на встрече (алкоголь)", "S02")),
                ContactRole.CURATOR, listOf("Не принимай напиток"),
            )
            llm2.enqueue(LlmBehavior.Reply(good))
            val plan = h2.send(DialogueInput.Skip).filterIsInstance<DialogueEffect.SavePlan>().single().plan
            plan.source shouldBe TextSourceEvening.LLM
            plan.recommendations.map { it.text } shouldContainExactly listOf("Откажись от напитка на встрече (алкоголь)")
            plan.avoid shouldContainExactly listOf("Не принимай напиток")
        }
    }

    "remarks keep the 4:1 balance" {
        runTest {
            val s14 = scenario("S14")
            val greens = listOf("06:00", "07:00", "08:00", "09:00").map { item(s14, Level.GREEN, "2024-01-01T${it}:00Z") }
            val remark = EveningTurnReply(TurnKind.REMARK, "Похоже, в следующий раз стоит сделать паузу раньше.", false, false, true)
            val h = Harness(FakeLlmClient(LlmBehavior.Reply(remark)))
            h.start(input(llm = true, items = greens + agenda[1]))
            h.send(DialogueInput.Rating("4"))
            h.say("Я спокойно провёл утро")
            h.say("Семья")
            repeat(4) { h.say("Был в кафе с друзьями") }
            h.send(DialogueInput.Finish)
            val r = h.record
            r.positiveCount shouldBe 4
            r.remarkCount shouldBe 1
            r.turns.count { it.type == TurnType.REMARK } shouldBe 1
            (r.positiveCount >= FeedbackBalance.RATIO * r.remarkCount) shouldBe true
            r.situations.shouldBeEmpty()
            h.saved.record.shouldBeInstanceOf<EveningRecord>()
        }
    }
})
