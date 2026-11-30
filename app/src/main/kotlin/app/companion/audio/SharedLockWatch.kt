package app.companion.audio

import app.companion.speech.LockWatch

/**
 * Один [LockWatch] (`LockStateMonitor`) на двух владельцев (8.11, 8.14, конфликт 9):
 * - `AndroidSilentPromptNotifier` вызывает [start] и [stop], пока есть активные уведомления Подсказок;
 * - Активная_сессия вызывает [hold] и [release] (`PrivatePromptPorts.holdLockWatch`/`releaseLockWatch`).
 *
 * Монитор работает, пока его держит хотя бы один владелец. Сессия не заменяет обработчик уведомлений:
 * смены состояния всегда уходят обработчику из [start], если он есть.
 */
class SharedLockWatch(private val monitor: LockWatch) : LockWatch {
    private var callback: ((Boolean) -> Unit)? = null
    private var sessionHolding = false

    override fun lockedNow(): Boolean = monitor.lockedNow()

    @Synchronized
    override fun start(onChange: (locked: Boolean) -> Unit) {
        callback = onChange
        monitor.start(::dispatch)
    }

    @Synchronized
    override fun stop() {
        callback = null
        if (!sessionHolding) monitor.stop()
    }

    /** Начало Активной_сессии. */
    @Synchronized
    fun hold() {
        sessionHolding = true
        monitor.start(::dispatch)
    }

    /** Конец Активной_сессии: монитор остаётся, пока уведомления Подсказок его держат. */
    @Synchronized
    fun release() {
        sessionHolding = false
        if (callback == null) monitor.stop()
    }

    private fun dispatch(locked: Boolean) {
        val listener = synchronized(this) { callback }
        listener?.invoke(locked)
    }
}
