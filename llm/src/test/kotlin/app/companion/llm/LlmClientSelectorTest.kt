package app.companion.llm

import app.companion.core.consent.ConsentPolicy
import app.companion.core.consent.ConsentState
import app.companion.core.consent.ToggleConsent
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.DaytimeReply
import app.companion.core.llm.LlmMode
import app.companion.core.llm.LlmResult
import app.companion.core.llm.SituationReply
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.net.InetAddress
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

private fun okEnvelope(content: String): String = buildJsonObject {
    put("choices", buildJsonArray {
        add(buildJsonObject {
            put("message", buildJsonObject { put("role", "assistant"); put("content", JsonPrimitive(content)) })
        })
    })
}.toString()

private class FakeClock(var now: Instant) : Clock {
    override fun now(): Instant = now
    override fun zone(): ZoneId = ZoneId.of("UTC")
}

class LlmClientSelectorTest : FunSpec({

    lateinit var server: MockWebServer
    var key: String? = TEST_KEY
    var consent = true
    var networkUp = true
    var model: String? = "gpt-test-model"
    var invalidCalls = 0

    fun selector(
        consentCheck: (Instant) -> Boolean = { consent },
        clock: Clock = Clock.System,
    ): LlmClientSelector {
        val keyProvider = { key }
        val transport = OpenAiTransport("http://127.0.0.1:${server.port}", apiKey = keyProvider)
        val online = OpenAiLlmClient(keyProvider, { model }, { invalidCalls++ }, transport)
        return LlmClientSelector(online, keyProvider, consentCheck, { networkUp }, clock)
    }

    beforeTest {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        key = TEST_KEY; consent = true; networkUp = true; model = "gpt-test-model"; invalidCalls = 0
    }
    afterTest { server.shutdown() }

    test("no key / no consent / no network -> base mode with reason, no request") {
        val cases = listOf(
            Triple<() -> Unit, BaseModeReason, String>({ key = null }, BaseModeReason.NO_KEY, "null key"),
            Triple({ key = "  " }, BaseModeReason.NO_KEY, "blank key"),
            Triple({ consent = false }, BaseModeReason.NO_CONSENT, "consent off"),
            Triple({ networkUp = false }, BaseModeReason.NO_NETWORK, "network down"),
        )
        for ((setup, reason, _) in cases) {
            key = TEST_KEY; consent = true; networkUp = true
            setup()
            val s = selector()
            s.mode.value shouldBe LlmMode.BaseMode(reason)
            s.daytimePrompt(daytimePayload) shouldBe LlmResult.BaseModeRequired(reason)
            s.eveningTurn(eveningPayload) shouldBe LlmResult.BaseModeRequired(reason)
            s.analyzeSituation(situationPayload) shouldBe LlmResult.BaseModeRequired(reason)
            s.planTomorrow(planPayload) shouldBe LlmResult.BaseModeRequired(reason)
            s.mode.value shouldBe LlmMode.BaseMode(reason)
        }
        server.requestCount shouldBe 0
    }

    test("failing providers count as unmet conditions, not crashes") {
        val s = LlmClientSelector(
            OpenAiLlmClient({ TEST_KEY }, transport = OpenAiTransport("http://127.0.0.1:${server.port}", apiKey = { TEST_KEY })),
            apiKey = { TEST_KEY },
            openAiAllowed = { error("consent store unavailable") },
            network = { true },
        )
        s.daytimePrompt(daytimePayload) shouldBe LlmResult.BaseModeRequired(BaseModeReason.NO_CONSENT)
        server.requestCount shouldBe 0
    }

    test("consent toggled on applies only to requests started more than 1 s later (ConsentPolicy)") {
        val changed = Instant.parse("2026-10-31T12:00:00Z")
        val clock = FakeClock(changed.plusMillis(500))
        val state = ConsentState(openAi = ToggleConsent(true, Timestamp.of(changed, ZoneId.of("UTC"))))
        val s = selector(consentCheck = { ConsentPolicy.openAiAllowed(state, it) }, clock = clock)
        s.daytimePrompt(daytimePayload) shouldBe LlmResult.BaseModeRequired(BaseModeReason.NO_CONSENT)
        server.requestCount shouldBe 0

        clock.now = changed.plusSeconds(2)
        server.enqueue(MockResponse().setBody(okEnvelope("""{"text":"Perhaps take a pause."}""")))
        s.daytimePrompt(daytimePayload) shouldBe LlmResult.Ok(DaytimeReply("Perhaps take a pause."))
        server.requestCount shouldBe 1
    }

    test("happy path through the selector: online mode, model id from provider in body") {
        val s = selector()
        s.mode.value shouldBe LlmMode.Online
        server.enqueue(MockResponse().setBody(okEnvelope("""{"advice":"Perhaps call the curator.","dangerSignal":false,"isLegalQuestion":false}""")))
        s.analyzeSituation(situationPayload) shouldBe LlmResult.Ok(SituationReply("Perhaps call the curator.", false, false))
        s.mode.value shouldBe LlmMode.Online
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        body["model"]!!.jsonPrimitive.content shouldBe "gpt-test-model"
        body.toString() shouldNotContain TEST_KEY

        model = null
        server.enqueue(MockResponse().setBody(okEnvelope("""{"text":"ok"}""")))
        s.daytimePrompt(daytimePayload)
        Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["model"]!!.jsonPrimitive.content shouldBe
            OpenAiLlmClient.DEFAULT_MODEL
    }

    test("401 -> KEY_INVALID, callback once, base mode without network until the key changes") {
        val s = selector()
        server.enqueue(MockResponse().setResponseCode(401))
        s.daytimePrompt(daytimePayload) shouldBe LlmResult.BaseModeRequired(BaseModeReason.KEY_INVALID)
        invalidCalls shouldBe 1
        s.mode.value shouldBe LlmMode.BaseMode(BaseModeReason.KEY_INVALID)

        repeat(3) { s.eveningTurn(eveningPayload) shouldBe LlmResult.BaseModeRequired(BaseModeReason.KEY_INVALID) }
        server.requestCount shouldBe 1
        invalidCalls shouldBe 1
        s.refresh() shouldBe LlmMode.BaseMode(BaseModeReason.KEY_INVALID)

        key = "sk-test-1111"
        s.refresh() shouldBe LlmMode.Online
        server.enqueue(MockResponse().setBody(okEnvelope("""{"text":"ok"}""")))
        s.daytimePrompt(daytimePayload) shouldBe LlmResult.Ok(DaytimeReply("ok"))
        server.requestCount shouldBe 2
        server.takeRequest(); server.takeRequest().getHeader("Authorization") shouldBe "Bearer sk-test-1111"
        invalidCalls shouldBe 1
    }

    test("daytime timeout -> TIMEOUT in base mode, exactly one request") {
        val s = selector()
        server.enqueue(MockResponse().setBody(okEnvelope("""{"text":"late"}""")).setHeadersDelay(6, TimeUnit.SECONDS))
        val start = System.nanoTime()
        s.daytimePrompt(daytimePayload) shouldBe LlmResult.BaseModeRequired(BaseModeReason.TIMEOUT)
        ((System.nanoTime() - start) / 1_000_000 in 2_500..5_500) shouldBe true
        server.requestCount shouldBe 1
        s.mode.value shouldBe LlmMode.Online
    }
})
