package app.companion

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.companion.content.AppContent
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.EscalationManager
import app.companion.core.evening.AgendaCollector
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.LlmMode
import app.companion.core.model.Language
import app.companion.core.model.ScenarioId
import app.companion.core.model.SignId
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordKind
import app.companion.core.record.SessionRecorder
import app.companion.core.record.TextSourceEvening
import app.companion.core.risk.PromptRateLimiter
import app.companion.core.risk.PromptSource
import app.companion.core.risk.RiskAgent
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.signing.IntegrityResult
import app.companion.core.signing.SignatureVerifier
import app.companion.core.signing.SummarySigner
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.SignWindow
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.core.speech.OutputKind
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.PrivatePromptOutput
import app.companion.core.speech.RouteState
import app.companion.core.speech.SilentPromptNotifier
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Clock
import app.companion.data.erase.AllDataEraser
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.SecretStore
import app.companion.data.settings.SettingsRepository
import app.companion.data.store.EncryptedSessionStore
import app.companion.di.TestLlmEnvironment
import app.companion.llm.LlmClientSelector
import app.companion.screens.Screens
import app.companion.state.AppState
import app.companion.ui.consent.ConsentText
import app.companion.ui.help.HelpController
import app.companion.ui.help.HelpMode
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.net.InetAddress
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Сквозной тест Базового_режима без сети и без API_ключа (задача 29.2).
 *
 * Проверяет реальный Hilt-граф `:app`, `:data`, `:core`, `:llm`, `:ui`:
 * - S02 -> Статическая_подсказка через фейковый [VoiceOutput];
 * - S11 -> экран помощи красного Уровня с Кнопками_звонка;
 * - вечерний диалог проходит 6 этапов, План_на_завтра строится `BasePlanBuilder`,
 *   запись сохраняется зашифрованной и подписанной (подпись проверяется `SignatureVerifier`);
 * - `LlmClient` не делает ни одного сетевого вызова.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class BaseModeE2eTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var eraser: AllDataEraser
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var consents: ConsentRepository
    @Inject lateinit var secrets: SecretStore
    @Inject lateinit var state: AppState
    @Inject lateinit var content: AppContent
    @Inject lateinit var matcher: ScenarioMatcher
    @Inject lateinit var promptSource: PromptSource
    @Inject lateinit var escalation: EscalationManager
    @Inject lateinit var recorder: SessionRecorder
    @Inject lateinit var agenda: AgendaCollector
    @Inject lateinit var clock: Clock
    @Inject lateinit var keywords: KeywordSignSource
    @Inject lateinit var danger: DangerSignalDetector
    @Inject lateinit var signWindow: SignWindow
    @Inject lateinit var helpController: HelpController
    @Inject lateinit var selector: LlmClientSelector
    @Inject lateinit var sessions: EncryptedSessionStore
    @Inject lateinit var signer: SummarySigner
    @Inject lateinit var screens: Screens

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        TestLlmEnvironment.baseUrl = server.url("/").toString()
        TestLlmEnvironment.networkOnline = false
        hiltRule.inject()
    }

    @After
    fun tearDown() {
        runBlocking { eraser.deleteAllData() }
        helpController.close()
        server.shutdown()
    }

    @Test
    fun baseModeOfflineEndToEnd() = runBlocking {
        eraser.deleteAllData()
        settings.setLanguage(Language.RU)
        settings.setTextMode(true)
        consents.confirm(ConsentText.VERSION, Language.RU, openAi = false, curatorNotify = false)
        secrets.setContact(ContactRole.CURATOR, "+380501112233")
        secrets.setContact(ContactRole.TRUSTED_PERSON, "+380504445566")
        waitUntil {
            state.settings.value.language == Language.RU &&
                state.settings.value.textMode &&
                state.contacts.value.curator != null
        }

        val privateRoute = RouteState.Private(
            listOf(OutputDevice(OutputKind.WIRED_HEADPHONES, DeviceKey.of(3, null, "Headset"), "Headset")),
        )
        val fakeVoice = RecordingVoiceOutput()
        val promptOutput = PrivatePromptOutput(
            voice = fakeVoice,
            route = { privateRoute },
            volumePercent = { 100 },
            silent = SilentPromptNotifier { _, _ -> false },
            clock = clock,
        )
        val agent = RiskAgent(
            matcher = matcher,
            limiter = PromptRateLimiter(),
            prompts = promptSource,
            output = promptOutput,
            escalation = escalation,
            recorder = recorder,
            agenda = agenda,
            clock = clock,
            context = state::dialogueContext,
            keywords = keywords,
            danger = danger,
            window = signWindow,
        )

        // 1. Дневная ситуация S02 -> Статическая_подсказка через фейковый VoiceOutput.
        agent.onSigns(setOf(SignId("drink_offer")))
        val s02Prompt = content.library.byId(ScenarioId("S02"))!!
            .staticPrompt.getValue(Language.RU).forForm(state.settings.value.addressForm)
        assertEquals(listOf(s02Prompt), fakeVoice.spoken)
        assertTrue(selector.mode.value is LlmMode.BaseMode)
        assertEquals(BaseModeReason.NO_KEY, (selector.mode.value as LlmMode.BaseMode).reason)

        // 2. Сигнал S11 -> красный Уровень, HelpScreen и кнопки звонка.
        agent.onSigns(setOf(SignId("danger_signal")))
        val helpVm = screens.help()
        waitUntil { helpVm.state.value.mode == HelpMode.RED_HELP }
        assertTrue(ContactRole.CURATOR in helpVm.state.value.buttons)
        assertTrue(ContactRole.TRUSTED_PERSON in helpVm.state.value.buttons)
        val s11Prompt = content.library.byId(ScenarioId("S11"))!!
            .staticPromptWithoutHelpline!!.getValue(Language.RU).forForm(state.settings.value.addressForm)
        assertTrue(fakeVoice.spoken.contains(s11Prompt))

        // 3. Вечерний диалог проходит 6 этапов, план из BasePlanBuilder, запись сохранена и подписана.
        val eveningVm = withContext(Dispatchers.Main) { screens.evening() }
        waitUntil { !eveningVm.state.value.starting }
        assertEquals(1, eveningVm.state.value.stage)

        withContext(Dispatchers.Main) { eveningVm.onRating(4) }
        var guard = 0
        while (!eveningVm.state.value.awaitingSignature && !eveningVm.state.value.dialogueEnded && guard++ < 40) {
            delay(50)
            val current = eveningVm.state.value
            if (!current.awaitingSignature && !current.dialogueEnded && !current.ratingButtons) {
                withContext(Dispatchers.Main) {
                    if (current.stage == 2) eveningVm.onSendText("Спокойный день") else eveningVm.onSkip()
                }
            }
        }
        assertEquals(6, eveningVm.state.value.stage)
        assertTrue(eveningVm.state.value.awaitingSignature)
        val plan = eveningVm.state.value.plan
        assertNotNull(plan)
        assertEquals(TextSourceEvening.BASE_MODE, plan!!.source)

        withContext(Dispatchers.Main) { eveningVm.onSignChoice(true) }
        waitUntil { eveningVm.state.value.saved }

        val headers = sessions.list()
        val eveningHeader = headers.firstOrNull { it.kind == RecordKind.EVENING }
        assertNotNull(eveningHeader)
        val savedRecord = sessions.get(eveningHeader!!.id) as? EveningRecord
        assertNotNull(savedRecord)
        val summaryRecord = savedRecord!!.summary
        assertNotNull(summaryRecord)
        assertFalse(summaryRecord!!.unsigned)
        assertNotNull(summaryRecord.signature)
        assertEquals(
            IntegrityResult.CONFIRMED,
            SignatureVerifier().verify(summaryRecord.summary, summaryRecord.signature!!, signer.publicKeyX509()),
        )

        // 4. Ни одного сетевого вызова.
        assertEquals(0, server.requestCount)
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Timed out waiting for condition after ${timeoutMs}ms")
            }
            delay(25)
        }
    }

    private class RecordingVoiceOutput : VoiceOutput {
        val spoken = mutableListOf<String>()
        override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult {
            spoken += text
            return SpeakResult.Completed
        }

        override fun stop() = Unit
        override fun readiness(language: Language) = TtsReadiness.READY
        override val speaking: StateFlow<Boolean> = MutableStateFlow(false)
    }
}
