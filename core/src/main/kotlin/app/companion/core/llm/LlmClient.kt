package app.companion.core.llm

import kotlinx.coroutines.flow.StateFlow

/**
 * Клиент языковой модели для четырёх задач (16.1). Любая ошибка, тайм-аут или отсутствие ключа,
 * согласия или сети возвращается как [LlmResult.BaseModeRequired]; повторных запросов нет (16.6).
 * Тайм-ауты задач: [LlmTimeouts].
 */
interface LlmClient {
    val mode: StateFlow<LlmMode>
    suspend fun daytimePrompt(payload: LlmPayload): LlmResult<DaytimeReply>
    suspend fun eveningTurn(payload: LlmPayload): LlmResult<EveningTurnReply>
    suspend fun analyzeSituation(payload: LlmPayload): LlmResult<SituationReply>
    suspend fun planTomorrow(payload: LlmPayload): LlmResult<PlanReply>
}

/** Тайм-ауты ответа (16.6): 3 с для дневной Подсказки, 10 с для вечерних задач. */
object LlmTimeouts {
    const val DAYTIME_MS: Long = 3_000
    const val EVENING_MS: Long = 10_000

    fun forTask(task: LlmTask): Long = when (task) {
        LlmTask.DAYTIME_PROMPT -> DAYTIME_MS
        LlmTask.EVENING_TURN, LlmTask.SITUATION_ANALYSIS, LlmTask.PLAN_TOMORROW -> EVENING_MS
    }
}
