package app.companion.core.speech

/** Как закончился очередной сеанс распознавания (7.3). */
enum class RecognizerEnd {
    /** Речь не распознана: обычное окончание, не ошибка. */
    NO_MATCH,

    /** Тишина дольше таймаута: обычное окончание, не ошибка. */
    SPEECH_TIMEOUT,

    /** Ошибка распознавателя (сеть, клиент, занят, аудио и т. п.). */
    ERROR,
}

/** Решение после окончания сеанса распознавания. */
sealed interface RetryDecision {
    /** Перезапустить распознавание через [afterMs] мс (не больше 2000, 7.3). */
    data class Restart(val afterMs: Long) : RetryDecision

    /** Прекратить перезапуски до конца Активной_сессии (7.5). */
    data object GiveUp : RetryDecision
}

/**
 * Политика перезапуска распознавания (7.3, 7.5). Чистая, без таймеров: вызывающий сам ждёт [RetryDecision.Restart.afterMs].
 *
 * Ошибки считаются подряд; успешный фрагмент ([onSuccess]) сбрасывает счётчик. При [maxConsecutive] ошибках подряд
 * политика отвечает [RetryDecision.GiveUp] и дальше только его, пока не вызван [reset] (новая сессия).
 * [RecognizerEnd.NO_MATCH] и [RecognizerEnd.SPEECH_TIMEOUT] — обычные окончания: перезапуск сразу, счётчик не растёт.
 */
class RecognizerRetryPolicy(
    private val maxConsecutive: Int = 3,
    private val restartDelayMs: Long = 500,
) {
    init {
        require(maxConsecutive >= 1) { "maxConsecutive must be >= 1" }
        require(restartDelayMs in 0..MAX_RESTART_DELAY_MS) { "restartDelayMs must be in 0..$MAX_RESTART_DELAY_MS" }
    }

    private var consecutiveErrors = 0

    /** Политика отказалась от перезапусков до конца сессии. */
    var gaveUp: Boolean = false
        private set

    /** Ошибка распознавания. */
    fun onError(): RetryDecision = onEnd(RecognizerEnd.ERROR)

    /** Окончание сеанса распознавания любого вида. */
    fun onEnd(end: RecognizerEnd): RetryDecision {
        if (gaveUp) return RetryDecision.GiveUp
        return when (end) {
            RecognizerEnd.NO_MATCH, RecognizerEnd.SPEECH_TIMEOUT -> RetryDecision.Restart(0)
            RecognizerEnd.ERROR -> {
                consecutiveErrors++
                if (consecutiveErrors >= maxConsecutive) {
                    gaveUp = true
                    RetryDecision.GiveUp
                } else {
                    RetryDecision.Restart(restartDelayMs)
                }
            }
        }
    }

    /** Получен непустой фрагмент: перезапуск удался, счётчик сбрасывается. */
    fun onSuccess() {
        if (!gaveUp) consecutiveErrors = 0
    }

    /** Начало новой Активной_сессии. */
    fun reset() {
        consecutiveErrors = 0
        gaveUp = false
    }

    companion object {
        const val MAX_RESTART_DELAY_MS = 2_000L
    }
}
