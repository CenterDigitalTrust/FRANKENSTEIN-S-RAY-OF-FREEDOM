package app.companion.llm

import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.DaytimeReply
import app.companion.core.llm.EveningTurnReply
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmMode
import app.companion.core.llm.LlmPayload
import app.companion.core.llm.LlmResult
import app.companion.core.llm.LlmTimeouts
import app.companion.core.llm.PlanReply
import app.companion.core.llm.SituationReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Боевой клиент OpenAI поверх [OpenAiTransport] (16.1).
 *
 * - Модель берётся из [model] на каждый запрос (настройки, 16.10); пусто — [DEFAULT_MODEL].
 * - Один запрос на вызов, повторов нет (16.6). Тайм-аут — `withTimeoutOrNull` по [LlmTimeouts] поверх `callTimeout` транспорта.
 * - HTTP 401 → `KEY_INVALID`: [onKeyInvalid] вызывается один раз на ключ (ключ помечается недействительным,
 *   Пользователь видит одно сообщение), дальше Базовый_режим без сети до замены ключа (16.9).
 * - Любое исключение превращается в [LlmResult.BaseModeRequired], сессия и диалог не прерываются (16.11).
 *
 * Ответ не фильтруется здесь: `ResponseFilter` и проверка формата — в вызывающем компоненте (16.7).
 * Ключ не логируется и не попадает в сообщения.
 */
class OpenAiLlmClient(
    private val apiKey: () -> String?,
    private val model: () -> String? = { DEFAULT_MODEL },
    private val onKeyInvalid: () -> Unit = {},
    private val transport: OpenAiTransport = OpenAiTransport(apiKey = apiKey),
) : LlmClient {

    private val lock = Any()

    /** Ключ, на который OpenAI ответил 401. Хранится только в памяти. */
    @Volatile
    private var invalidKey: String? = null

    private val _mode = MutableStateFlow<LlmMode>(LlmMode.Online)
    override val mode: StateFlow<LlmMode> = _mode.asStateFlow()

    /** Текущий ключ помечен недействительным после ответа 401. */
    fun isKeyInvalid(): Boolean {
        val key = currentKey() ?: return false
        return key == invalidKey
    }

    /** Пересчитывает [mode] для текущего ключа (после замены ключа в настройках). */
    fun refreshMode(): LlmMode {
        val value = if (isKeyInvalid()) LlmMode.BaseMode(BaseModeReason.KEY_INVALID) else LlmMode.Online
        _mode.value = value
        return value
    }

    override suspend fun daytimePrompt(payload: LlmPayload): LlmResult<DaytimeReply> = call(payload, JsonSchemas.DAYTIME)
    override suspend fun eveningTurn(payload: LlmPayload): LlmResult<EveningTurnReply> = call(payload, JsonSchemas.EVENING_TURN)
    override suspend fun analyzeSituation(payload: LlmPayload): LlmResult<SituationReply> = call(payload, JsonSchemas.SITUATION)
    override suspend fun planTomorrow(payload: LlmPayload): LlmResult<PlanReply> = call(payload, JsonSchemas.PLAN)

    private suspend fun <T> call(payload: LlmPayload, format: ReplyFormat<T>): LlmResult<T> {
        val key = currentKey() ?: return LlmResult.BaseModeRequired(BaseModeReason.NO_KEY)
        if (key == invalidKey) {
            _mode.value = LlmMode.BaseMode(BaseModeReason.KEY_INVALID)
            return LlmResult.BaseModeRequired(BaseModeReason.KEY_INVALID)
        }
        _mode.value = LlmMode.Online
        val result = try {
            withTimeoutOrNull(LlmTimeouts.forTask(payload.task)) {
                transport.complete(payload, currentModel(), format)
            } ?: LlmResult.BaseModeRequired(BaseModeReason.TIMEOUT)
        } catch (_: TimeoutCancellationException) {
            LlmResult.BaseModeRequired(BaseModeReason.TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LlmResult.BaseModeRequired(BaseModeReason.NETWORK_ERROR)
        }
        if (result is LlmResult.BaseModeRequired && result.reason == BaseModeReason.KEY_INVALID) markInvalid(key)
        return result
    }

    private fun markInvalid(key: String) {
        val firstTime = synchronized(lock) {
            if (invalidKey == key) false else { invalidKey = key; true }
        }
        _mode.value = LlmMode.BaseMode(BaseModeReason.KEY_INVALID)
        if (firstTime) {
            try {
                onKeyInvalid()
            } catch (_: Exception) {
                // Ошибка отметки ключа не прерывает сессию (16.11).
            }
        }
    }

    private fun currentKey(): String? = try {
        apiKey()?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    private fun currentModel(): String = try {
        model()?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MODEL
    } catch (_: Exception) {
        DEFAULT_MODEL
    }

    companion object {
        /** Модель по умолчанию, пока в настройках не выбрана другая (16.10, О1). */
        const val DEFAULT_MODEL: String = "gpt-4o-mini"
    }
}
