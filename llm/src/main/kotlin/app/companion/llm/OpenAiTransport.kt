package app.companion.llm

import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.LlmPayload
import app.companion.core.llm.LlmResult
import app.companion.core.llm.LlmTimeouts
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Единственное место, знающее формат API OpenAI. `POST {baseUrl}/v1/chat/completions`, только HTTPS
 * (HTTP допускается лишь для loopback-адреса тестового сервера). Ключ берётся из [apiKey] на каждый запрос
 * и уходит только в заголовок `Authorization`. Тела запросов и ответов и ключ не логируются.
 * Повторов нет (16.6): `retryOnConnectionFailure(false)`, один вызов на запрос.
 */
class OpenAiTransport(
    baseUrl: String = DEFAULT_BASE_URL,
    private val apiKey: () -> String?,
    client: OkHttpClient = OkHttpClient(),
) {
    private val endpoint: HttpUrl = baseUrl.toHttpUrl().also {
        require(it.isHttps || isLoopback(it.host)) { "OpenAI base URL must use HTTPS" }
    }.newBuilder().addPathSegments("v1/chat/completions").build()

    private val client: OkHttpClient = client.newBuilder().retryOnConnectionFailure(false).build()

    /** Один запрос задачи [LlmPayload.task]; `callTimeout` — [LlmTimeouts.forTask] (3 с днём, 10 с вечером). */
    suspend fun <T> complete(payload: LlmPayload, model: String, format: ReplyFormat<T>): LlmResult<T> {
        val key = apiKey()?.takeIf { it.isNotBlank() } ?: return LlmResult.BaseModeRequired(BaseModeReason.NO_KEY)
        val body = OpenAiDto.encode(OpenAiDto.request(payload, model, format)).toRequestBody(JSON)
        val request = try {
            Request.Builder().url(endpoint).header("Authorization", "Bearer $key").post(body).build()
        } catch (_: IllegalArgumentException) {
            // Недопустимые символы в ключе; сообщение исключения не используется, чтобы не раскрыть ключ.
            return LlmResult.BaseModeRequired(BaseModeReason.KEY_INVALID)
        }
        val call = client.newBuilder()
            .callTimeout(LlmTimeouts.forTask(payload.task), TimeUnit.MILLISECONDS)
            .build()
            .newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resume(LlmResult.BaseModeRequired(ioReason(e)))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { read(it, format) }
                    } catch (e: IOException) {
                        LlmResult.BaseModeRequired(ioReason(e))
                    }
                    cont.resume(result)
                }
            })
        }
    }

    private fun <T> read(response: Response, format: ReplyFormat<T>): LlmResult<T> {
        if (response.code == 401) return LlmResult.BaseModeRequired(BaseModeReason.KEY_INVALID)
        if (!response.isSuccessful) return LlmResult.BaseModeRequired(BaseModeReason.HTTP_ERROR)
        val text = response.body?.string() ?: return LlmResult.BaseModeRequired(BaseModeReason.BAD_FORMAT)
        return try {
            LlmResult.Ok(OpenAiDto.parseReply(text, format))
        } catch (_: SerializationException) {
            LlmResult.BaseModeRequired(BaseModeReason.BAD_FORMAT)
        } catch (_: IllegalArgumentException) {
            LlmResult.BaseModeRequired(BaseModeReason.BAD_FORMAT)
        }
    }

    private fun ioReason(e: IOException): BaseModeReason =
        if (e is InterruptedIOException) BaseModeReason.TIMEOUT else BaseModeReason.NO_NETWORK

    companion object {
        const val DEFAULT_BASE_URL: String = "https://api.openai.com"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        private fun isLoopback(host: String): Boolean =
            host == "localhost" || host == "::1" || host.startsWith("127.")
    }
}
