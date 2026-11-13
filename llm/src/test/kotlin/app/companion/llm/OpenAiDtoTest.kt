package app.companion.llm

import app.companion.core.llm.DaytimeReply
import app.companion.core.llm.LlmJson
import app.companion.core.llm.LlmPayload
import app.companion.core.llm.LlmTask
import app.companion.core.llm.PlannedRecommendation
import app.companion.core.llm.PromptTemplates
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class OpenAiDtoTest : FunSpec({

    val payloads = listOf(daytimePayload, eveningPayload, situationPayload, planPayload)

    test("request contains only system prompt and allowlisted payload, store=false, strict json_schema") {
        for (payload in payloads) {
            val format = JsonSchemas.forTask(payload.task)
            val body = Json.parseToJsonElement(OpenAiDto.encode(OpenAiDto.request(payload, "gpt-4o-mini", format))).jsonObject

            body.keys shouldContainExactlyInAnyOrder setOf("model", "messages", "temperature", "store", "response_format")
            body["model"]!!.jsonPrimitive.content shouldBe "gpt-4o-mini"
            body["store"]!!.jsonPrimitive.boolean shouldBe false
            body["temperature"]!!.jsonPrimitive.double shouldBe 0.3

            val rf = body["response_format"]!!.jsonObject
            rf["type"]!!.jsonPrimitive.content shouldBe "json_schema"
            val js = rf["json_schema"]!!.jsonObject
            js["name"]!!.jsonPrimitive.content shouldBe format.name
            js["strict"]!!.jsonPrimitive.boolean shouldBe true
            js["schema"] shouldBe format.schema

            val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
            messages shouldHaveSize 2
            messages[0]["role"]!!.jsonPrimitive.content shouldBe "system"
            messages[0]["content"]!!.jsonPrimitive.content shouldBe PromptTemplates.systemPrompt(payload)
            messages[1]["role"]!!.jsonPrimitive.content shouldBe "user"
            val user = messages[1]["content"]!!.jsonPrimitive.content
            user shouldBe LlmJson.encodeToString(LlmPayload.serializer(), payload)
            val userKeys = Json.parseToJsonElement(user).jsonObject.keys
            (userKeys - LlmPayload.ALLOWED_KEYS) shouldBe emptySet()
        }
    }

    test("format of another task is rejected") {
        shouldThrow<IllegalArgumentException> { OpenAiDto.request(daytimePayload, "m", JsonSchemas.PLAN) }
    }

    test("schemas match DTO field names and are strict") {
        fun check(schema: JsonObject, descriptor: SerialDescriptor) {
            val names = (0 until descriptor.elementsCount).map { descriptor.getElementName(it) }
            schema["type"]!!.jsonPrimitive.content shouldBe "object"
            schema["properties"]!!.jsonObject.keys shouldContainExactlyInAnyOrder names
            schema["required"]!!.jsonArray.map { it.jsonPrimitive.content } shouldContainExactlyInAnyOrder names
            schema["additionalProperties"]!!.jsonPrimitive.boolean shouldBe false
        }
        for (task in LlmTask.entries) {
            val f = JsonSchemas.forTask(task)
            f.task shouldBe task
            check(f.schema, f.serializer.descriptor)
        }
        val items = JsonSchemas.PLAN.schema["properties"]!!.jsonObject["recommendations"]!!.jsonObject["items"]!!.jsonObject
        check(items, PlannedRecommendation.serializer().descriptor)
    }

    test("reply content is parsed into core DTO; unknown fields are BAD_FORMAT-errors") {
        val ok = """{"id":"x","choices":[{"index":0,"message":{"role":"assistant","content":"{\"text\":\"Hi\"}"}}]}"""
        OpenAiDto.parseReply(ok, JsonSchemas.DAYTIME) shouldBe DaytimeReply("Hi")
        val extra = """{"choices":[{"message":{"content":"{\"text\":\"Hi\",\"x\":1}"}}]}"""
        shouldThrow<Exception> { OpenAiDto.parseReply(extra, JsonSchemas.DAYTIME) }
        shouldThrow<IllegalArgumentException> { OpenAiDto.parseReply("""{"choices":[]}""", JsonSchemas.DAYTIME) }
    }
})
