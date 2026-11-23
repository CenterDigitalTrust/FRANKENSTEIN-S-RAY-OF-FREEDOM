package app.companion.core.speech

import app.companion.core.model.Language
import app.companion.core.time.Timestamp
import kotlinx.serialization.Serializable

/** Как Подсказка дошла до Пользователя; записывается в `TriggerEntry.delivery` (10.7, 10.16). */
@Serializable
enum class DeliveryMode { SPOKEN, SILENT_NOTIFICATION }

/** Почему Подсказка показана Тихим_уведомлением_подсказки вместо речи. */
enum class SilentReason {
    /** Маршрут вывода не приватный: динамик, колонка или устройство без ответа (8.3, 8.9). */
    NO_PRIVATE_ROUTE,

    /** Громкость Voice_Output 0 % (8.9). */
    VOLUME_ZERO,

    /** Движок синтеза ещё инициализируется (8.9). */
    TTS_NOT_READY,

    /** Нет голоса языка, отказ движка или инициализация дольше 5 с (8.7). */
    TTS_UNAVAILABLE,

    /** Ошибка синтеза до или во время речи (8.8). */
    TTS_ERROR,

    /** Приватный_аудиовывод отключился во время речи (8.4). */
    ROUTE_LOST,
}

/** Итог доставки Подсказки. */
sealed interface DeliveryResult {
    /** Речь завершена в момент [at]. */
    data class Spoken(val at: Timestamp) : DeliveryResult

    /** Тихое_уведомление_подсказки опубликовано в момент [at]. */
    data class SilentNotification(val at: Timestamp, val reason: SilentReason) : DeliveryResult

    /** Ни речи, ни уведомления (10.13). */
    data object NotDelivered : DeliveryResult
}

/** Способ доставки; `null` — Подсказка не доставлена. */
val DeliveryResult.mode: DeliveryMode?
    get() = when (this) {
        is DeliveryResult.Spoken -> DeliveryMode.SPOKEN
        is DeliveryResult.SilentNotification -> DeliveryMode.SILENT_NOTIFICATION
        DeliveryResult.NotDelivered -> null
    }

/** Доставка дневной Подсказки и фраз красного Уровня: речь в Приватный_аудиовывод или Тихое_уведомление_подсказки. */
interface PromptOutput {
    /** Возвращается после окончания речи или публикации тихого уведомления. Повторной речи не бывает. */
    suspend fun deliver(text: String, language: Language): DeliveryResult
}

/** Решение до начала речи. */
sealed interface DeliveryDecision {
    data object Speak : DeliveryDecision

    data class Silent(val reason: SilentReason) : DeliveryDecision
}

/** Правило выбора пути доставки (8.1, 8.7, 8.9). */
object DeliveryPolicy {
    /**
     * Speak ⇔ маршрут [RouteState.Private] ∧ громкость > 0 ∧ движок [TtsReadiness.READY].
     * Причина тишины выбирается по порядку проверок: маршрут, громкость, готовность движка.
     */
    fun decide(route: RouteState, volumePercent: Int, readiness: TtsReadiness): DeliveryDecision = when {
        route !is RouteState.Private -> DeliveryDecision.Silent(SilentReason.NO_PRIVATE_ROUTE)
        volumePercent <= 0 -> DeliveryDecision.Silent(SilentReason.VOLUME_ZERO)
        readiness == TtsReadiness.INITIALIZING -> DeliveryDecision.Silent(SilentReason.TTS_NOT_READY)
        readiness == TtsReadiness.UNAVAILABLE -> DeliveryDecision.Silent(SilentReason.TTS_UNAVAILABLE)
        else -> DeliveryDecision.Speak
    }
}

/**
 * Показ Тихого_уведомления_подсказки: короткий звук, вибрация и полный текст с учётом режима звука,
 * «Не беспокоить» и блокировки экрана (8.9–8.14). `false` — уведомление не опубликовано.
 */
fun interface SilentPromptNotifier {
    suspend fun show(text: String, language: Language): Boolean
}
