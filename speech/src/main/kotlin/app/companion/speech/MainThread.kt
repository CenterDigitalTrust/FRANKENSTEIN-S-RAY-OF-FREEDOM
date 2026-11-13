package app.companion.speech

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Отменяемое отложенное действие. */
fun interface Cancellable {
    fun cancel()
}

/**
 * Главный поток. Все вызовы `SpeechRecognizer` идут только через него.
 * В JVM-тестах подменяется ручными часами.
 */
interface MainThread {
    /** Выполняет [action] на главном потоке (сразу, если вызов уже на нём). */
    fun post(action: () -> Unit)

    /** Выполняет [action] на главном потоке через [delayMs] мс. */
    fun postDelayed(delayMs: Long, action: () -> Unit): Cancellable

    /** Монотонное время в мс. */
    fun now(): Long
}

/** [MainThread] на `Handler` главного `Looper`. */
class HandlerMainThread : MainThread {
    private val handler = Handler(Looper.getMainLooper())

    override fun post(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else handler.post(action)
    }

    override fun postDelayed(delayMs: Long, action: () -> Unit): Cancellable {
        val runnable = Runnable(action)
        handler.postDelayed(runnable, delayMs.coerceAtLeast(0))
        return Cancellable { handler.removeCallbacks(runnable) }
    }

    override fun now(): Long = SystemClock.uptimeMillis()
}
