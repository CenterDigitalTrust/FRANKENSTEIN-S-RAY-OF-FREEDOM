package app.companion.llm

import app.companion.core.escalation.ContactRole
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.DaytimeReply
import app.companion.core.llm.EveningTurnReply
import app.companion.core.llm.LlmResult
import app.companion.core.llm.PlanReply
import app.companion.core.llm.PlannedRecommendation
import app.companion.core.llm.SituationReply
import app.companion.core.llm.TurnKind
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

private fun envelope(content: String): String = buildJsonObject {
    put("id", "chatcmpl-1")
    put("choices", buildJsonArray {
        add(buildJsonObject {
            put("index", 0)
            put("message", buildJsonObject { put("role", "assistant"); put("content", JsonPrimitive(content)) })
        })
    })
}.toString()

class OpenAiTransportTest : FunSpec({

    lateinit var server: MockWebServer
    lateinit var transport: OpenAiTransport

    beforeTest {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        transport = OpenAiTransport("http://127.0.0.1:${server.port}", apiKey = { TEST_KEY })
    }
    afterTest { server.shutdown() }

    test("success: POST /v1/chat/completions with bearer key, four tasks parsed") {
        server.enqueue(MockResponse().setBody(envelope("""{"text":"Perhaps take a pause."}""")))
        transport.complete(daytimePayload, "gpt-4o-mini", JsonSchemas.DAYTIME) shouldBe
            LlmResult.Ok(DaytimeReply("Perhaps take a pause."))
        val req = server.takeRequest()
        req.method shouldBe "POST"
        req.path shouldBe "/v1/chat/completions"
        req.getHeader("Authorization") shouldBe "Bearer $TEST_KEY"
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        body["store"]!!.jsonPrimitive.boolean shouldBe false
        body["model"]!!.jsonPrimitive.content shouldBe "gpt-4o-mini"
        body.toString() shouldNotContain TEST_KEY

        server.enqueue(MockResponse().setBody(envelope(
            """{"kind":"POSITIVE","text":"Well done.","isLegalQuestion":false,"dangerSignal":false,"aboutScenario":true}""",
        )))
        transport.complete(eveningPayload, "m", JsonSchemas.EVENING_TURN) shouldBe
            LlmResult.Ok(EveningTurnReply(TurnKind.POSITIVE, "Well done.", false, false, true))

        server.enqueue(MockResponse().setBody(envelope("""{"advice":"Perhaps call the curator.","dangerSignal":false,"isLegalQuestion":false}""")))
        transport.complete(situationPayload, "m", JsonSchemas.SITUATION) shouldBe
            LlmResult.Ok(SituationReply("Perhaps call the curator.", false, false))

        server.enqueue(MockResponse().setBody(envelope(
            """{"recommendations":[{"text":"Call the curator","scenarioId":"S03"}],"callRole":"CURATOR","avoid":[]}""",
        )))
        transport.complete(planPayload, "m", JsonSchemas.PLAN) shouldBe
            LlmResult.Ok(PlanReply(listOf(PlannedRecommendation("Call the curator", "S03")), ContactRole.CURATOR, emptyList()))
    }

    test("401 -> KEY_INVALID, 500 -> HTTP_ERROR") {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid"}"""))
        transport.complete(daytimePayload, "m", JsonSchemas.DAYTIME) shouldBe LlmResult.BaseModeRequired(BaseModeReason.KEY_INVALID)
        server.enqueue(MockResponse().setResponseCode(500))
        transport.complete(daytimePayload, "m", JsonSchemas.DAYTIME) shouldBe LlmResult.BaseModeRequired(BaseModeReason.HTTP_ERROR)
        server.requestCount shouldBe 2
    }

    test("slow daytime response -> TIMEOUT after 3 s callTimeout, no retry") {
        server.enqueue(MockResponse().setBody(envelope("""{"text":"late"}""")).setHeadersDelay(6, TimeUnit.SECONDS))
        val start = System.nanoTime()
        transport.complete(daytimePayload, "m", JsonSchemas.DAYTIME) shouldBe LlmResult.BaseModeRequired(BaseModeReason.TIMEOUT)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        (elapsedMs in 2_500..5_500) shouldBe true
        server.requestCount shouldBe 1
    }

    test("garbage or schema-violating content -> BAD_FORMAT") {
        server.enqueue(MockResponse().setBody("not json"))
        transport.complete(daytimePayload, "m", JsonSchemas.DAYTIME) shouldBe LlmResult.BaseModeRequired(BaseModeReason.BAD_FORMAT)
        server.enqueue(MockResponse().setBody(envelope("""{"advice":"x"}""")))
        transport.complete(situationPayload, "m", JsonSchemas.SITUATION) shouldBe LlmResult.BaseModeRequired(BaseModeReason.BAD_FORMAT)
    }

    test("no key -> NO_KEY without request; unreachable host -> NO_NETWORK") {
        OpenAiTransport("http://127.0.0.1:${server.port}", apiKey = { null })
            .complete(daytimePayload, "m", JsonSchemas.DAYTIME) shouldBe LlmResult.BaseModeRequired(BaseModeReason.NO_KEY)
        server.requestCount shouldBe 0
        val freePort = ServerSocket(0).use { it.localPort }
        OpenAiTransport("http://127.0.0.1:$freePort", apiKey = { TEST_KEY })
            .complete(daytimePayload, "m", JsonSchemas.DAYTIME) shouldBe LlmResult.BaseModeRequired(BaseModeReason.NO_NETWORK)
    }

    test("plain HTTP to a non-loopback host is rejected") {
        shouldThrow<IllegalArgumentException> { OpenAiTransport("http://api.openai.com", apiKey = { TEST_KEY }) }
        OpenAiTransport(apiKey = { TEST_KEY }) // HTTPS по умолчанию
    }

    test("key never appears in logs or console output") {
        val logged = StringBuilder()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) { logged.append(record.message).append(record.thrown).append('\n') }
            override fun flush() = Unit
            override fun close() = Unit
        }.apply { level = Level.ALL }
        val root = Logger.getLogger("")
        val okLogger = Logger.getLogger("okhttp3").apply { level = Level.ALL }
        root.addHandler(handler)
        val console = ByteArrayOutputStream()
        val out = System.out
        val err = System.err
        System.setOut(PrintStream(console, true))
        System.setErr(PrintStream(console, true))
        try {
            server.enqueue(MockResponse().setBody(envelope("""{"text":"ok"}""")))
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("garbage"))
            repeat(3) { transport.complete(daytimePayload, "m", JsonSchemas.DAYTIME) }
        } finally {
            System.setOut(out)
            System.setErr(err)
            root.removeHandler(handler)
            okLogger.level = null
        }
        server.takeRequest().getHeader("Authorization") shouldBe "Bearer $TEST_KEY"
        logged.toString() shouldNotContain TEST_KEY
        console.toString() shouldNotContain TEST_KEY
    }
})
