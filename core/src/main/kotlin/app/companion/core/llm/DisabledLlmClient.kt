package app.companion.core.llm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Клиент без сети: всегда Базовый_режим с заданной причиной (16.4). */
class DisabledLlmClient(val reason: BaseModeReason = BaseModeReason.NO_KEY) : LlmClient {
    override val mode: StateFlow<LlmMode> = MutableStateFlow<LlmMode>(LlmMode.BaseMode(reason)).asStateFlow()

    private val result = LlmResult.BaseModeRequired(reason)

    override suspend fun daytimePrompt(payload: LlmPayload): LlmResult<DaytimeReply> = result
    override suspend fun eveningTurn(payload: LlmPayload): LlmResult<EveningTurnReply> = result
    override suspend fun analyzeSituation(payload: LlmPayload): LlmResult<SituationReply> = result
    override suspend fun planTomorrow(payload: LlmPayload): LlmResult<PlanReply> = result
}
