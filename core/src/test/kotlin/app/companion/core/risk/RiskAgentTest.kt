package app.companion.core.risk

import app.companion.core.FakeClock
import app.companion.core.FakeLlmClient
import app.companion.core.InMemorySessionStore
import app.companion.core.LlmBehavior
import app.companion.core.escalation.CallLauncher
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifier
import app.companion.core.escalation.CuratorNotifyStatus
import app.companion.core.escalation.EscalationManager
import app.companion.core.escalation.EscalationPolicy
import app.companion.core.escalation.HelpContacts
import app.companion.core.escalation.HelpUi
import app.companion.core.escalation.SupportPhraseScheduler
import app.companion.core.evening.AgendaCollector
import app.companion.core.evening.BaseModeTemplates
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.realPacks
import app.companion.core.llm.DisabledLlmClient
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.model.SignId
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.RecordCodec
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionRecorder
import app.companion.core.record.TriggerOutcome
import app.companion.core.scenario.BuiltInLibrary
import app.companion.core.scenario.ScenarioLibraryLoader
import app.companion.core.scenario.ScenarioParser
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.SignWindow
import app.companion.core.signs.realSignConfig
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.RouteState
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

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

/** Только фиктивный номер. */
private const val DUMMY = "000 000 000"

private fun ids(vararg s: String) = s.map(::SignId).toSet()

@OptIn(ExperimentalCoroutinesApi::class)
private class FakeVoice(private val scope: TestScope) : VoiceOutput {
    var result: SpeakResult = SpeakResult.Completed
    val spoken = mutableListOf<Pair<String, Long>>()
    override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult {
        check(route == OutputRoute.PRIVATE_ONLY) { "day prompts go only to the private route" }
        spoken += text to scope.currentTime
        return result
    }
    override fun stop() = Unit
    override fun readiness(language: Language) = TtsReadiness.READY
    override val speaking: StateFlow<Boolean> = MutableStateFlow(false)
}

private class FakeUi : HelpUi {
    var red = 0
    var orange = 0
    override fun showOrangeOffer(buttons: Set<ContactRole>, offerText: String?) { orange++ }
    override fun showRedHelp(buttons: Set<ContactRole>, curatorStatus: CuratorNotifyStatus?) { red++ }
    override fun showSupportPhrase(text: String) = Unit
    override fun showCuratorNotNotified() = Unit
    override val userFeelsBetter = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    override val dialedRoles = MutableSharedFlow<ContactRole>(extraBufferCapacity = 8)
}

/** Наушники подключены: до задачи 11.11 RiskAgent сам вызывает `speak(…, PRIVATE_ONLY)`. */
private val privateRoute = RouteState.Private(emptyList())

private class Harness(val test: TestScope, llm: LlmClient = DisabledLlmClient()) {
    val clock = FakeClock()
    val store = InMemorySessionStore()
    val recorder = SessionRecorder(store, clock, sleeper = {}, newId = { RecordId("r1") })
    val voice = FakeVoice(test)
    val ui = FakeUi()
    val limiter = PromptRateLimiter()
    val agenda = AgendaCollector(recorder)
    val contacts = HelpContacts(DUMMY, null, null, null)
    val ctx = DialogueContext(Language.RU, AddressForm.INFORMAL, packs.getValue(Language.RU))
    val escalation = EscalationManager(
        policy = EscalationPolicy(),
        notifier = object : CuratorNotifier {
            override val available = false
            override suspend fun notify(scenarioName: String, at: Timestamp) = false
        },
        ui = ui, voice = voice, route = { privateRoute },
        calls = object : CallLauncher { override fun dial(role: ContactRole) = Unit },
        recorder = recorder, curatorConsent = { false }, contacts = { contacts }, language = { Language.RU },
        support = SupportPhraseScheduler(voice, ui, { privateRoute }, { listOf("Я рядом.") }, { Language.RU }),
        clock = clock, scope = test.backgroundScope,
    )
    val prompts = PromptSource(
        llm = llm,
        filter = ResponseFilter(
            packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() },
            dispatcher = StandardTestDispatcher(test.testScheduler),
        ),
        format = FormatChecker(packs),
        requestBuilder = LlmRequestBuilder(packs),
        helpContacts = { contacts },
    )
    val agent = RiskAgent(
        ScenarioMatcher(library), limiter, prompts, voice, escalation, recorder, agenda, clock, { ctx },
        keywords = KeywordSignSource(realSignConfig()),
        danger = DangerSignalDetector.from(packs, realSignConfig()),
        window = SignWindow(clock = clock),
    )

    suspend fun open() = recorder.open(RecordKind.ACTIVE_SESSION)
    suspend fun close(): ActiveSessionRecord {
        recorder.close(CloseReason.USER_STOP)
        return store.get(RecordId("r1")) as ActiveSessionRecord
    }
}

private fun staticRu(id: String) = library.scenarios.single { it.id.value == id }.staticPrompt.getValue(Language.RU).informal

@OptIn(ExperimentalCoroutinesApi::class)
class RiskAgentTest : StringSpec({

    "drink_offer: S02 orange static prompt spoken, trigger recorded, curator offered" {
        runTest {
            val h = Harness(this)
            h.open()
            h.agent.onSigns(ids("drink_offer"))
            runCurrent()
            h.voice.spoken.first().first shouldBe staticRu("S02")
            (h.voice.spoken.first().second <= 4_000) shouldBe true
            h.voice.spoken.map { it.first } shouldContain
                packs.getValue(Language.RU).templates.text(BaseModeTemplates.CURATOR_OFFER, AddressForm.INFORMAL)
            h.ui.orange shouldBe 1
            val rec = h.close()
            rec.triggers.single().let {
                it.scenarioId shouldBe "S02"
                it.level shouldBe Level.ORANGE
                it.outcome shouldBe TriggerOutcome.SPOKEN
                it.source shouldBe TextSource.STATIC
                it.promptText shouldBe staticRu("S02")
                it.signLabels shouldHaveSize 1
            }
            rec.agenda.single().success shouldBe false
            rec.positiveCount shouldBe 0
        }
    }

    "danger_signal: S11 spoken without LLM, onRed called, not limited after 6 prompts" {
        runTest {
            val llm = FakeLlmClient(LlmBehavior.Text("Похоже, сейчас непросто. Сделай паузу."))
            val h = Harness(this, llm)
            h.open()
            repeat(6) { h.limiter.onCompleted(ScenarioId("X$it"), Level.YELLOW, h.clock.now()) }
            h.agent.onSigns(ids("drink_offer"))
            h.agent.onSigns(ids("danger_signal"))
            runCurrent()
            llm.payloads.shouldBeEmpty()
            h.ui.red shouldBe 1
            h.voice.spoken.single().let { (text, at) ->
                text shouldBe library.scenarios.single { it.id.value == "S11" }
                    .staticPromptWithoutHelpline!!.getValue(Language.RU).informal
                (at <= 2_000) shouldBe true
            }
            val rec = h.close()
            rec.triggers.map { it.scenarioId to it.outcome } shouldBe
                listOf("S02" to TriggerOutcome.SUPPRESSED, "S11" to TriggerOutcome.SPOKEN)
            rec.triggers[0].suppression shouldBe SuppressionReason.HOURLY_LIMIT
            rec.agenda.single().level shouldBe Level.RED
        }
    }

    "repeat within 600 s is suppressed with SCENARIO_REPEAT" {
        runTest {
            val h = Harness(this)
            h.open()
            h.agent.onSigns(ids("drink_offer"))
            h.clock.advanceSeconds(100)
            h.agent.onSigns(ids("drink_offer"))
            val rec = h.close()
            rec.triggers.map { it.outcome } shouldBe listOf(TriggerOutcome.SPOKEN, TriggerOutcome.SUPPRESSED)
            rec.triggers[1].suppression shouldBe SuppressionReason.SCENARIO_REPEAT
            rec.triggers[1].promptText shouldBe null
        }
    }

    "dismiss command within 30 s marks the trigger and blocks the scenario" {
        runTest {
            val h = Harness(this)
            h.open()
            h.agent.onSigns(ids("drink_offer"))
            h.clock.advanceSeconds(20)
            h.agent.onUserUtterance("Всё в порядке")
            h.clock.advanceSeconds(700)
            h.agent.onSigns(ids("drink_offer"))
            val rec = h.close()
            rec.triggers[0].dismissedByUser shouldBe true
            rec.triggers[1].suppression shouldBe SuppressionReason.USER_DISMISSED
        }
    }

    "dismiss command after 30 s is ignored" {
        runTest {
            val h = Harness(this)
            h.open()
            h.agent.onSigns(ids("drink_offer"))
            h.clock.advanceSeconds(31)
            h.agent.onUserUtterance("Всё в порядке")
            h.close().triggers.single().dismissedByUser shouldBe false
        }
    }

    "voice failure: not spoken, not counted in limits, no agenda" {
        runTest {
            val h = Harness(this)
            h.open()
            h.voice.result = SpeakResult.NotStarted
            h.agent.onSigns(ids("drink_offer"))
            h.voice.result = SpeakResult.Failed
            h.agent.onSigns(ids("drink_offer"))
            val rec = h.close()
            rec.triggers.map { it.outcome } shouldBe listOf(TriggerOutcome.NOT_SPOKEN, TriggerOutcome.NOT_SPOKEN)
            rec.triggers.forEach { it.promptText shouldBe null }
            rec.agenda.shouldBeEmpty()
            h.ui.orange shouldBe 0
        }
    }

    "refused_offer: S14 green goes to agenda as success and counts as positive" {
        runTest {
            val h = Harness(this)
            h.open()
            h.agent.onSigns(ids("refused_offer"))
            h.agenda.items().single().let {
                it.scenarioId shouldBe ScenarioId("S14")
                it.success shouldBe true
            }
            val rec = h.close()
            rec.agenda.single().success shouldBe true
            rec.positiveCount shouldBe 1
            h.ui.orange shouldBe 0
        }
    }

    "no match: nothing spoken or recorded" {
        runTest {
            val h = Harness(this)
            h.open()
            h.agent.onSigns(ids("unknown_sign"))
            h.agent.onSigns(emptySet())
            h.voice.spoken.shouldBeEmpty()
            h.close().triggers.shouldBeEmpty()
        }
    }

    "transcript text never reaches records, journal or LLM payloads" {
        runTest {
            val marker = "zqxmarker"
            val llm = FakeLlmClient()
            val h = Harness(this, llm)
            h.open()
            h.agent.onTranscript("Ну что, давай выпьем по пиву? $marker")
            h.clock.advanceSeconds(1)
            h.agent.onTranscript("я не хочу жить $marker")
            runCurrent()
            h.voice.spoken.first().first shouldBe staticRu("S02")
            h.ui.red shouldBe 1
            llm.payloads.size shouldBe 1
            llm.payloads.forEach { it.toString() shouldNotContain marker }
            h.store.openJournals().values.flatMap { it.second }.forEach {
                RecordCodec.encodeEvent(it).toString(Charsets.UTF_8) shouldNotContain marker
            }
            h.agenda.items().forEach { it.toString() shouldNotContain marker }
            val rec = h.close()
            rec.triggers.map { it.scenarioId } shouldBe listOf("S02", "S11")
            Json.encodeToString(SessionRecord.serializer(), rec) shouldNotContain marker
        }
    }
})
