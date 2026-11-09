package app.companion.core

import app.companion.core.escalation.ContactRole
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.DaytimeReply
import app.companion.core.llm.EveningTurnReply
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmMode
import app.companion.core.llm.LlmPayload
import app.companion.core.llm.LlmResult
import app.companion.core.llm.PlanReply
import app.companion.core.llm.PlannedRecommendation
import app.companion.core.llm.SituationReply
import app.companion.core.llm.TurnKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Поведение [FakeLlmClient] на один запрос. */
sealed interface LlmBehavior {
    /** Ответ с текстом: для каждой задачи строится типовой DTO с этим текстом. */
    data class Text(val text: String) : LlmBehavior

    /** Ответ с готовым DTO; тип должен совпадать с задачей вызова, иначе [IllegalStateException]. */
    data class Reply(val value: Any) : LlmBehavior

    /** Ответ, содержащий выражение из Списка_запрещённых_выражений (проверки 23.5). */
    data class Forbidden(val expression: String, val text: String = "Похоже, $expression.") : LlmBehavior

    /** Требование Базового_режима с причиной (16.4, 16.6). */
    data class BaseMode(val reason: BaseModeReason) : LlmBehavior

    /** Исключение из клиента. */
    data class Fail(val error: Throwable = IllegalStateException("fake LLM failure")) : LlmBehavior

    /** Задержка [ms] перед поведением [then]; тайм-аут вызывающего кода проверяется виртуальным или коротким реальным временем. */
    data class Delay(val ms: Long, val then: LlmBehavior) : LlmBehavior
}

/**
 * Программируемый [LlmClient] для тестов (16.6, 23.5). Поведения берутся из очереди [enqueue] по одному на запрос,
 * при пустой очереди используется [default]. Каждый полученный [LlmPayload] пишется в [payloads] до обработки.
 * Собственных тайм-аутов нет: их применяет вызывающий код.
 */
class FakeLlmClient(
    var default: LlmBehavior = LlmBehavior.BaseMode(BaseModeReason.NO_KEY),
    initialMode: LlmMode = LlmMode.Online,
) : LlmClient {
    private val modeState = MutableStateFlow(initialMode)
    override val mode: StateFlow<LlmMode> = modeState.asStateFlow()

    private val lock = Any()
    private val queue = ArrayDeque<LlmBehavior>()
    private val log = mutableListOf<LlmPayload>()

    /** Все полученные запросы в порядке поступления. */
    val payloads: List<LlmPayload> get() = synchronized(lock) { log.toList() }

    fun enqueue(vararg behaviors: LlmBehavior): FakeLlmClient = apply { synchronized(lock) { queue.addAll(behaviors) } }

    fun setMode(value: LlmMode) {
        modeState.value = value
    }

    fun clear() = synchronized(lock) {
        queue.clear()
        log.clear()
    }

    override suspend fun daytimePrompt(payload: LlmPayload): LlmResult<DaytimeReply> =
        handle(payload) { DaytimeReply(it) }

    override suspend fun eveningTurn(payload: LlmPayload): LlmResult<EveningTurnReply> =
        handle(payload) { EveningTurnReply(TurnKind.ANSWER, it, isLegalQuestion = false, dangerSignal = false, aboutScenario = false) }

    override suspend fun analyzeSituation(payload: LlmPayload): LlmResult<SituationReply> =
        handle(payload) { SituationReply(it, dangerSignal = false, isLegalQuestion = false) }

    override suspend fun planTomorrow(payload: LlmPayload): LlmResult<PlanReply> =
        handle(payload) { PlanReply(listOf(PlannedRecommendation(it, null)), ContactRole.CURATOR, emptyList()) }

    private suspend inline fun <reified T : Any> handle(payload: LlmPayload, crossinline fromText: (String) -> T): LlmResult<T> {
        val behavior = synchronized(lock) {
            log += payload
            queue.removeFirstOrNull() ?: default
        }
        return run(behavior) { fromText(it) }
    }

    private suspend inline fun <reified T : Any> run(behavior: LlmBehavior, crossinline fromText: (String) -> T): LlmResult<T> {
        var b = behavior
        while (b is LlmBehavior.Delay) {
            delay(b.ms)
            b = b.then
        }
        return when (b) {
            is LlmBehavior.Text -> LlmResult.Ok(fromText(b.text))
            is LlmBehavior.Forbidden -> LlmResult.Ok(fromText(b.text))
            is LlmBehavior.Reply -> {
                val v = b.value
                check(v is T) { "Reply ${v::class.simpleName} does not match ${T::class.simpleName}" }
                LlmResult.Ok(v)
            }
            is LlmBehavior.BaseMode -> LlmResult.BaseModeRequired(b.reason)
            is LlmBehavior.Fail -> throw b.error
            is LlmBehavior.Delay -> error("unreachable")
        }
    }
}
