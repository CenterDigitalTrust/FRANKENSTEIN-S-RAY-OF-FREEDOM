package app.companion.core.gen

import app.companion.core.speech.DeviceAlertState
import app.companion.core.speech.RingerMode
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map

/** Событие устройства для Тихих_уведомлений_подсказки (8.11, 8.14). */
sealed interface LockEvent {
    /** Новая Подсказка публикуется в текущем состоянии блокировки. */
    data class Post(val text: String) : LockEvent

    /** Блокировка экрана (`isKeyguardLocked() == true`). */
    data object Lock : LockEvent

    /** `ACTION_SCREEN_OFF`: экран выключен, считается заблокированным. */
    data object ScreenOff : LockEvent

    /** `ACTION_USER_PRESENT`: разблокировка. */
    data object Unlock : LockEvent

    /** Пользователь закрыл уведомление; [index] берётся по модулю числа активных уведомлений. */
    data class Dismiss(val index: Int) : LockEvent
}

private val PROMPT_TEXTS = listOf(
    "Похоже, сейчас непросто. Сделай паузу.",
    "Схоже, зараз непросто. Зроби паузу.",
    "It seems hard right now. Take a pause.",
    "Возможно, стоит отойти. Позвони куратору.",
)

/** Режим звука × «Не беспокоить» × блокировка: все 12 сочетаний. */
fun Arb.Companion.deviceAlertState(): Arb<DeviceAlertState> = arbitrary {
    DeviceAlertState(locked = Arb.boolean().bind(), ringer = Arb.enum<RingerMode>().bind(), dndActive = Arb.boolean().bind())
}

/**
 * Последовательность 1..30 событий: публикации, блокировка, выключение экрана, разблокировка и закрытие уведомлений.
 * Публикации чаще остальных, чтобы активными были несколько уведомлений.
 */
fun Arb.Companion.lockEvents(): Arb<List<LockEvent>> {
    val post: Arb<LockEvent> = Arb.element(PROMPT_TEXTS).map { LockEvent.Post(it) }
    val lock: Arb<LockEvent> = Arb.constant(LockEvent.Lock)
    val screenOff: Arb<LockEvent> = Arb.constant(LockEvent.ScreenOff)
    val unlock: Arb<LockEvent> = Arb.constant(LockEvent.Unlock)
    val dismiss: Arb<LockEvent> = Arb.int(0..9).map { LockEvent.Dismiss(it) }
    // Повтор в списке задаёт вес: публикации 3, блокировка, экран и разблокировка по 2, закрытие 1.
    val event = Arb.choice(post, post, post, lock, lock, screenOff, screenOff, unlock, unlock, dismiss)
    return Arb.list(event, 1..30)
}
