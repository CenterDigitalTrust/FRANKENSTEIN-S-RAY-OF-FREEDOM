package app.companion.llm

import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.DaytimeReply
import app.companion.core.llm.DisabledLlmClient
import app.companion.core.llm.EveningTurnReply
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmMode
import app.companion.core.llm.LlmPayload
import app.companion.core.llm.LlmResult
import app.companion.core.llm.PlanReply
import app.companion.core.llm.SituationReply
import app.companion.core.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/**
 * Выбирает клиента для каждого запроса (16.4): [OpenAiLlmClient] — только если задан API_ключ, действует
 * Согласие_на_OpenAI для момента начала запроса и есть сеть; иначе [DisabledLlmClient] с причиной
 * `NO_KEY` / `NO_CONSENT` / `NO_NETWORK` и без сетевого запроса.
 *
 * [openAiAllowed] — семантика `ConsentPolicy.openAiAllowed(state, requestStartedAt)`: изменение переключателя
 * действует для запросов, начатых позже чем через 1 с (1.13). Ошибки провайдеров считаются невыполненным
 * условием и не прерывают сессию (16.11). [mode] — текущий выбор для статуса в настройках.
 */
class LlmClientSelector(
    private val online: OpenAiLlmClient,
    private val apiKey: () -> String?,
    private val openAiAllowed: (requestStartedAt: Instant) -> Boolean,
    private val network: NetworkMonitor,
    private val clock: Clock = Clock.System,
) : LlmClient {

    private val disabled: Map<BaseModeReason, DisabledLlmClient> =
        BaseModeReason.entries.associateWith { DisabledLlmClient(it) }

    private val _mode = MutableStateFlow<LlmMode>(LlmMode.BaseMode(BaseModeReason.NO_KEY))
    override val mode: StateFlow<LlmMode> = _mode.asStateFlow()

    init {
        refresh()
    }

    /** Пересчитывает выбор и [mode]; вызывать при смене ключа, согласия или сети. */
    fun refresh(): LlmMode {
        select()
        return _mode.value
    }

    override suspend fun daytimePrompt(payload: LlmPayload): LlmResult<DaytimeReply> =
        route { it.daytimePrompt(payload) }

    override suspend fun eveningTurn(payload: LlmPayload): LlmResult<EveningTurnReply> =
        route { it.eveningTurn(payload) }

    override suspend fun analyzeSituation(payload: LlmPayload): LlmResult<SituationReply> =
        route { it.analyzeSituation(payload) }

    override suspend fun planTomorrow(payload: LlmPayload): LlmResult<PlanReply> =
        route { it.planTomorrow(payload) }

    private suspend inline fun <T> route(request: (LlmClient) -> LlmResult<T>): LlmResult<T> {
        val client = select()
        val result = request(client)
        // После ответа 401 статус сразу показывает KEY_INVALID.
        if (client === online) _mode.value = online.mode.value
        return result
    }

    private fun select(): LlmClient {
        val reason = blockingReason()
        _mode.value = if (reason == null) online.refreshMode() else LlmMode.BaseMode(reason)
        return if (reason == null) online else disabled.getValue(reason)
    }

    private fun blockingReason(): BaseModeReason? = when {
        !safe { !apiKey().isNullOrBlank() } -> BaseModeReason.NO_KEY
        !safe { openAiAllowed(clock.now()) } -> BaseModeReason.NO_CONSENT
        !safe { network.isAvailable() } -> BaseModeReason.NO_NETWORK
        else -> null
    }

    private inline fun safe(check: () -> Boolean): Boolean = try {
        check()
    } catch (_: Exception) {
        false
    }
}
