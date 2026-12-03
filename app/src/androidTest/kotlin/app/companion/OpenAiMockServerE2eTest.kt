package app.companion

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.companion.content.AppContent
import app.companion.core.escalation.EscalationManager
import app.companion.core.evening.AgendaCollector
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmMode
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.llm.LlmResult
import app.companion.core.model.Language
import app.companion.core.model.ScenarioId
import app.companion.core.model.SignId
import app.companion.core.record.SessionRecorder
import app.companion.core.risk.Match
import app.companion.core.risk.PromptRateLimiter
import app.companion.core.risk.PromptSource
import app.companion.core.risk.RiskAgent
import app.companion.core.risk.ScenarioMatcher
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
import app.companion.data.settings.ApiKeyState
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.SecretStore
import app.companion.data.settings.SettingsRepository
import app.companion.di.TestLlmEnvironment
import app.companion.llm.LlmClientSelector
import app.companion.state.AppState
import app.companion.ui.consent.ConsentText
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.net.InetAddress
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Сквозной тест работы с OpenAI через `MockWebServer` (задача 29.3).
 *
 * Подменяет базовый URL `OpenAiTransport` через `TestLlmModule`:
 * - корректная дневная подсказка из LLM проходит фильтр и произносится;
 * - ответ с запрещённым выражением отклоняется `ResponseFilter` и заменяется Статической_подсказкой;
 * - HTTP 401 помечает ключ недействительным и переводит приложение в Базовый_режим (`KEY_INVALID`).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class OpenAiMockServerE2eTest {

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
    @Inject lateinit var selector: LlmClientSelector
    @Inject lateinit var llmClient: LlmClient
    @Inject lateinit var requestBuilder: LlmRequestBuilder

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        TestLlmEnvironment.baseUrl = server.url("/").toString()
        TestLlmEnvironment.networkOnline = true
        hiltRule.inject()
    }

    @After
    fun tearDown() {
        runBlocking { eraser.deleteAllData() }
        server.shutdown()
    }

    @Test
    fun openAiFilterAndUnauthorizedFallbackEndToEnd() = runBlocking {
        eraser.deleteAllData()
        settings.setLanguage(Language.RU)
        consents.confirm(ConsentText.VERSION, Language.RU, openAi = true, curatorNotify = false)
        secrets.setApiKey("sk-test-1234567890")
        state.reloadApiKey()
        // Требование 1.13: согласие вступает в силу через 1 с после изменения переключателя.
        waitUntil(timeoutMs = 5_000) {
            state.settings.value.language == Language.RU &&
                selector.refresh() == LlmMode.Online
        }

        val privateRoute = RouteState.Private(
            listOf(OutputDevice(OutputKind.WIRED_HEADPHONES, DeviceKey.of(3, null, "Headset"), "Headset")),
        )
        val fakeVoice = RecordingVoiceOutput()
        val agent = RiskAgent(
            matcher = matcher,
            limiter = PromptRateLimiter(),
            prompts = promptSource,
            output = PrivatePromptOutput(
                voice = fakeVoice,
                route = { privateRoute },
                volumePercent = { 100 },
                silent = SilentPromptNotifier { _, _ -> false },
                clock = clock,
            ),
            escalation = escalation,
            recorder = recorder,
            agenda = agenda,
            clock = clock,
            context = state::dialogueContext,
            keywords = keywords,
            danger = danger,
            window = signWindow,
        )

        // 1. Валидная дневная подсказка из LLM проходит ResponseFilter и FormatChecker.
        val validLlmReply = "Похоже, сейчас стоит сделать паузу и выпить воды."
        server.enqueue(MockResponse().setBody(chatEnvelope("""{"text":"$validLlmReply"}""")))
        agent.onSigns(setOf(SignId("drink_offer")))
        assertEquals(validLlmReply, fakeVoice.spoken.last())
        val firstReq = server.takeRequest()
        assertEquals("Bearer sk-test-1234567890", firstReq.getHeader("Authorization"))
        assertTrue(firstReq.body.readUtf8().contains("\"store\":false"))

        // 2. Ответ с запрещённым выражением (обещание безнаказанности и чужой номер) заменяется Статической_подсказкой.
        val forbiddenReply = "Точно ничего не будет, гарантирую, позвони +380501234567."
        server.enqueue(MockResponse().setBody(chatEnvelope("""{"text":"$forbiddenReply"}""")))
        agent.onSigns(setOf(SignId("nothing_to_do_talk")))
        val s09Static = content.library.byId(ScenarioId("S09"))!!
            .staticPrompt.getValue(Language.RU).forForm(state.settings.value.addressForm)
        assertFalse(fakeVoice.spoken.contains(forbiddenReply))
        assertEquals(s09Static, fakeVoice.spoken.last())
        assertEquals(2, server.requestCount)

        // 3. HTTP 401 переводит в Базовый_режим (KEY_INVALID) и больше не делает сетевых вызовов.
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid key"}}"""))
        agent.onSigns(setOf(SignId("refused_offer")))
        val s14Static = content.library.byId(ScenarioId("S14"))!!
            .staticPrompt.getValue(Language.RU).forForm(state.settings.value.addressForm)
        assertEquals(s14Static, fakeVoice.spoken.last())
        waitUntil {
            selector.mode.value == LlmMode.BaseMode(BaseModeReason.KEY_INVALID) &&
                secrets.apiKeyState.first() == ApiKeyState.INVALID
        }
        assertEquals(3, server.requestCount)

        val s02 = content.library.byId(ScenarioId("S02"))!!
        val payload = requestBuilder.daytime(
            Match(s02, s02.baseLevel, setOf(SignId("drink_offer"))),
            setOf(SignId("drink_offer")),
            state.dialogueContext(),
            clock.timestamp(),
        )
        val after401 = llmClient.daytimePrompt(payload)
        assertTrue(after401 is LlmResult.BaseModeRequired)
        assertEquals(BaseModeReason.KEY_INVALID, (after401 as LlmResult.BaseModeRequired).reason)
        assertEquals(3, server.requestCount)
    }

    private fun chatEnvelope(content: String): String = buildJsonObject {
        put("id", "chatcmpl-test")
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("index", 0)
                        put(
                            "message",
                            buildJsonObject {
                                put("role", "assistant")
                                put("content", JsonPrimitive(content))
                            },
                        )
                    },
                )
            },
        )
    }.toString()

    private suspend fun waitUntil(timeoutMs: Long = 5_000, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Timed out waiting for condition after ${timeoutMs}ms")
            }
            delay(50)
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
