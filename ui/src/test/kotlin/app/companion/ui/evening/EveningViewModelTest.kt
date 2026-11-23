package app.companion.ui.evening

import app.companion.core.SoftwareEcSigner
import app.companion.core.evening.AgendaItem
import app.companion.core.evening.DialogueEffect
import app.companion.core.evening.EveningDialogueMachine
import app.companion.core.evening.EveningInput
import app.companion.core.evening.LegalRouter
import app.companion.core.evening.SituationAdvisor
import app.companion.core.evening.WhyExplainer
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.LangFile
import app.companion.core.lang.LangFileSource
import app.companion.core.lang.LanguagePackLoader
import app.companion.core.llm.DisabledLlmClient
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.plan.BasePlanBuilder
import app.companion.core.plan.PlanExclusions
import app.companion.core.plan.TomorrowPlan
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordId
import app.companion.core.record.Speaker
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.scenario.BuiltInLibrary
import app.companion.core.scenario.ScenarioLibraryLoader
import app.companion.core.scenario.ScenarioParser
import app.companion.core.signing.DaySummaryCanonicalizer
import app.companion.core.signing.SigningFailure
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.SignDetectorConfig
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

private val langDir = File(System.getProperty("companion.langDir") ?: "../lang")
private val configDir = File(System.getProperty("companion.configDir") ?: "../config")
private val packs = LanguagePackLoader.loadAll(
    LangFileSource { langDir.listFiles().orEmpty().filter { it.isFile }.map { LangFile(it.name, it.readText(Charsets.UTF_8)) } },
).packs
private val library = ScenarioLibraryLoader(
    ScenarioParser(
        requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
        languagePacks = packs,
        allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
        knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
    ),
).load { BuiltInLibrary.files }
private val signConfig = SignDetectorConfig.parse(File(configDir, "sign-detectors.json").readText(Charsets.UTF_8))
private val ru = DialogueContext(Language.RU, AddressForm.INFORMAL, packs.getValue(Language.RU))
private val KYIV = ZoneId.of("Europe/Kyiv")

/** Часы, которые сдвигаются на 1 с при каждом запросе: реплики получают возрастающее время. */
private class TickingClock(private var current: Instant = Instant.parse("2024-01-01T19:00:00Z")) : Clock {
    override fun now(): Instant = current.also { current = current.plusSeconds(1) }
    override fun zone(): ZoneId = KYIV
}

private fun item(id: String, level: Level, iso: String): AgendaItem {
    val s = library.byId(ScenarioId(id))!!
    return AgendaItem(
        s.id, s.name.getValue(Language.RU), level, s.signs.take(1).map { it.label.getValue(Language.RU) },
        Timestamp.of(Instant.parse(iso), KYIV), level == Level.GREEN,
    )
}

/** S14 зелёный в 10:00 и S02 жёлтый в 14:05 по Киеву. */
private fun input() = EveningInput(
    RecordId("evening-1"), emptyList(),
    listOf(item("S14", Level.GREEN, "2024-01-01T08:00:00Z"), item("S02", Level.YELLOW, "2024-01-01T12:05:00Z")),
    emptyList(), "", emptyList(), PlanExclusions.NONE, llmAvailable = false,
)

private class RecordingStore : EveningStore {
    val plans = mutableListOf<TomorrowPlan>()
    val records = mutableListOf<EveningRecord>()
    var failRecord = false

    override suspend fun savePlan(plan: TomorrowPlan, noRecommendations: Boolean): Boolean {
        plans += plan
        return true
    }

    override suspend fun saveRecord(record: EveningRecord): Boolean {
        records += record
        return !failRecord
    }
}

private class RecordingVoiceOutput : VoiceOutput {
    val spoken = mutableListOf<String>()
    val routes = mutableListOf<OutputRoute>()
    override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult {
        spoken += text
        routes += route
        return SpeakResult.Completed
    }

    override fun stop() = Unit
    override fun readiness(language: Language) = TtsReadiness.READY
    override val speaking: StateFlow<Boolean> = MutableStateFlow(false)
}

/** Отдаёт заготовленные реплики, затем ждёт до отмены (микрофон «включён»). */
private class ScriptedVoiceInput(vararg replies: VoiceReply) : EveningVoiceInput {
    private val queue = ArrayDeque(replies.toList())
    var calls = 0
    var cancelled = 0
    override suspend fun listen(language: Language): VoiceReply {
        calls++
        queue.removeFirstOrNull()?.let { return it }
        try {
            awaitCancellation()
        } finally {
            cancelled++
        }
    }
}

private class Fixture(
    mode: EveningMode = EveningMode.TEXT,
    voice: ScriptedVoiceInput = ScriptedVoiceInput(),
    val signer: SoftwareEcSigner = SoftwareEcSigner(),
) {
    val clock = TickingClock()
    val machine = EveningDialogueMachine(
        library, ru, DisabledLlmClient(), ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() }),
        FormatChecker(packs), LegalRouter(packs), DangerSignalDetector(packs), WhyExplainer(),
        SituationAdvisor(KeywordSignSource(signConfig), ScenarioMatcher(library)), BasePlanBuilder(), LlmRequestBuilder(packs), clock,
    )
    val store = RecordingStore()
    val output = RecordingVoiceOutput()
    val voiceInput = voice
    val escalations = mutableListOf<DialogueEffect.Escalate>()
    val events = mutableListOf<RecordEvent>()
    val vm = EveningViewModel(
        machine, { input() }, Language.RU, mode, output, voiceInput, signer, store,
        onEscalate = { escalations += it }, onEvent = { events += it },
    )

    val state get() = vm.state.value

    /** Оценка, ответы этапа 2, четыре вопроса по S02 и описание ситуации — до этапа 4. */
    fun toStage4() {
        vm.onRating(4)
        vm.onSendText("Я спокойно провёл утро") shouldBe true
        vm.onSendText("Семья") shouldBe true
        repeat(4) { vm.onSendText("Был в кафе с друзьями") shouldBe true }
        vm.onSendText("Друг сказал: давай выпьем, и я не знал, что делать.") shouldBe true
        state.stage shouldBe 4
    }

    /** Пропускает вопросы до этапа 6. */
    fun skipToSummary() {
        var guard = 0
        while (!state.awaitingSignature && state.controlsVisible && guard++ < 50) vm.onSkip()
        state.awaitingSignature shouldBe true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class EveningViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    test("text mode, base mode: full pass reaches a signed SaveRecord and never uses voice (12.2, 12.14, 12.17, 21.2)") {
        val f = Fixture()
        f.state.starting shouldBe false
        f.state.textMode shouldBe true
        f.state.stage shouldBe 1
        f.state.baseModeLabel shouldBe "базовый режим"
        f.state.ratingButtons shouldBe true
        f.state.controlsVisible shouldBe true

        f.toStage4()
        f.state.inputLimit shouldBe EveningViewModel.MAX_QUESTION
        f.vm.onSendText("а".repeat(501)) shouldBe false
        f.state.inputError shouldBe InputError.TOO_LONG
        f.vm.onSendText("   ") shouldBe false
        f.state.inputError shouldBe InputError.EMPTY
        f.vm.onSendText("Как мне завтра провести вечер?") shouldBe true
        f.state.inputError.shouldBeNull()

        f.vm.onSkip()
        f.state.stage shouldBe 6
        f.state.plan.shouldNotBeNull()
        f.store.plans shouldHaveSize 1
        val summary = f.state.summary.shouldNotBeNull()
        summary.rating shouldBe DayRating.Value(4)
        f.state.awaitingSignature shouldBe true

        f.vm.onSignChoice(true)
        f.state.saved shouldBe true
        f.state.dialogueEnded shouldBe true
        f.state.controlsVisible shouldBe false
        val record = f.store.records.single()
        record.closeReason shouldBe CloseReason.DIALOGUE_COMPLETED
        record.rating shouldBe DayRating.Value(4)
        val s = record.summary.shouldNotBeNull()
        s.unsigned shouldBe false
        s.signature.shouldNotBeNull().hashHex shouldBe DaySummaryCanonicalizer.sha256Hex(DaySummaryCanonicalizer.bytes(s.summary))
        f.state.notices.shouldBeEmpty()

        // Чат: реплики агента и Пользователя; журнал получает события.
        f.state.chat.filter { it.speaker == Speaker.USER }.mapNotNull { it.text } shouldContain "Семья"
        f.state.chat.any { it.speaker == Speaker.USER && it.skipped } shouldBe true
        f.events.shouldNotBeEmpty()
        // Текстовый режим: микрофон и голос не используются (12.14).
        f.voiceInput.calls shouldBe 0
        f.output.spoken.shouldBeEmpty()
    }

    test("signing failure saves the summary «без подписи» and shows the error (21.5)") {
        val f = Fixture(signer = SoftwareEcSigner(failWith = SigningFailure.Reason.KEY_UNAVAILABLE))
        f.vm.onRating(3)
        f.skipToSummary()
        f.vm.onSignChoice(true)
        f.state.notices shouldContainExactly listOf(EveningNotice.SIGNING_FAILED)
        f.state.saved shouldBe true
        val s = f.store.records.single().summary.shouldNotBeNull()
        s.unsigned shouldBe true
        s.signature.shouldBeNull()
    }

    test("«Без подписи» saves without signature (21.4)") {
        val f = Fixture()
        f.vm.onRating(5)
        f.skipToSummary()
        f.vm.onSignChoice(false)
        val s = f.store.records.single().summary.shouldNotBeNull()
        s.unsigned shouldBe true
        s.signature.shouldBeNull()
        f.state.notices.shouldBeEmpty()
    }

    test("danger phrase is forwarded to escalation (12.18)") {
        val f = Fixture()
        f.vm.onRating(2)
        f.vm.onSendText("Мне так плохо, не хочу жить")
        f.escalations shouldContainExactly listOf(DialogueEffect.Escalate(ScenarioId("S11"), Level.RED))
        f.state.canListen shouldBe false
    }

    test("save failure keeps the record in memory; «Повторить» saves the same record (12.16)") {
        val f = Fixture()
        f.store.failRecord = true
        f.vm.onFinish()
        f.state.dialogueEnded shouldBe true
        f.state.saved shouldBe false
        f.state.notices shouldContain EveningNotice.RECORD_SAVE_FAILED
        f.vm.onDismissNotice(EveningNotice.RECORD_SAVE_FAILED)
        f.state.notices shouldContain EveningNotice.RECORD_SAVE_FAILED
        val first = f.store.records.single()
        first.closeReason shouldBe CloseReason.DIALOGUE_FINISHED_EARLY

        f.vm.onRetrySave()
        f.store.records shouldHaveSize 2
        f.state.saved shouldBe false

        f.store.failRecord = false
        f.vm.onRetrySave()
        f.store.records shouldHaveSize 3
        f.store.records.last() shouldBe first
        f.state.saved shouldBe true
        f.state.notices.shouldBeEmpty()
    }

    test("voice mode: turns are spoken, replies come from voice input, not recognized waits for «Сказать ещё раз» (12.15)") {
        val voice = ScriptedVoiceInput(VoiceReply.Recognized("4"), VoiceReply.NotRecognized)
        val f = Fixture(mode = EveningMode.VOICE, voice = voice)
        f.output.spoken.shouldNotBeEmpty()
        f.output.routes.toSet() shouldBe setOf(OutputRoute.ANY)
        f.state.stage shouldBe 2
        voice.calls shouldBe 2
        f.state.listening shouldBe false
        f.state.canListen shouldBe true
        f.machine.state.awaiting.shouldNotBeNull()

        f.vm.onListen()
        voice.calls shouldBe 3
        f.state.listening shouldBe true
        f.vm.onSkip()
        voice.cancelled shouldBe 1 // кнопка выключает микрофон текущего прослушивания
        voice.calls shouldBe 4 // следующий вопрос снова слушается автоматически
        f.state.listening shouldBe true
    }
})
