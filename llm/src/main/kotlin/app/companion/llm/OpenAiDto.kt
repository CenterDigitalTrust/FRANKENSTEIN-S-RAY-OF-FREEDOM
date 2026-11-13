package app.companion.llm

import app.companion.core.llm.LlmJson
import app.companion.core.llm.LlmPayload
import app.companion.core.llm.PromptTemplates
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Тело `POST /v1/chat/completions` со структурированным выводом (16.1, 16.10, ОД4). */
@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = OpenAiDto.TEMPERATURE,
    val store: Boolean = false,
    @SerialName("response_format") val responseFormat: ResponseFormat,
)

@Serializable
data class ChatMessage(val role: String, val content: String)

@Serializable
data class ResponseFormat(
    val type: String = "json_schema",
    @SerialName("json_schema") val jsonSchema: JsonSchemaSpec,
)

@Serializable
data class JsonSchemaSpec(val name: String, val strict: Boolean = true, val schema: JsonObject)

/** Конверт ответа: нужен только `choices[0].message.content`. */
@Serializable
data class ChatCompletionResponse(val choices: List<ChatChoice> = emptyList())

@Serializable
data class ChatChoice(val message: ChatReplyMessage? = null)

@Serializable
data class ChatReplyMessage(val content: String? = null)

/** Сборка запроса и разбор ответа. Единственный источник содержимого — [LlmPayload] из `LlmRequestBuilder`. */
object OpenAiDto {
    const val TEMPERATURE: Double = 0.3

    private val requestJson = Json { encodeDefaults = true; explicitNulls = false }
    private val envelopeJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /**
     * `system` — шаблон задачи из [PromptTemplates], `user` — JSON [LlmPayload] (поля разрешённого перечня, 16.5).
     * Другого текста в запросе нет.
     */
    fun request(payload: LlmPayload, model: String, format: ReplyFormat<*>): ChatCompletionRequest {
        require(format.task == payload.task) { "Reply format does not match task" }
        return ChatCompletionRequest(
            model = model,
            messages = listOf(
                ChatMessage("system", PromptTemplates.systemPrompt(payload)),
                ChatMessage("user", LlmJson.encodeToString(LlmPayload.serializer(), payload)),
            ),
            responseFormat = ResponseFormat(jsonSchema = JsonSchemaSpec(format.name, true, format.schema)),
        )
    }

    fun encode(request: ChatCompletionRequest): String =
        requestJson.encodeToString(ChatCompletionRequest.serializer(), request)

    /** Разбирает `choices[0].message.content` в DTO ответа; любая ошибка формата — исключение. */
    fun <T> parseReply(body: String, format: ReplyFormat<T>): T {
        val envelope = envelopeJson.decodeFromString(ChatCompletionResponse.serializer(), body)
        val content = envelope.choices.firstOrNull()?.message?.content
            ?: throw IllegalArgumentException("No content")
        return LlmJson.decodeFromString(format.serializer, content)
    }
}
