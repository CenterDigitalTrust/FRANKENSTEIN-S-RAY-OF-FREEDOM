package app.companion.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import app.companion.core.speech.RecognitionGate as GateRules

/**
 * Выключает распознавание, пока Voice_Output говорит, и включает его через 500 мс после окончания речи (8.2).
 * Интервалы тишины считаются по правилам `:core` [GateRules.mutedIntervals]: от начала речи до конца плюс хвост;
 * новая речь в пределах хвоста продлевает интервал.
 */
class RecognitionGate(
    private val target: MutableRecognition,
    private val mainThread: MainThread,
    private val tailMs: Long = GateRules.DEFAULT_TAIL_MS,
) {
    private var speakingSince: Long? = null
    private var lastInterval: LongRange? = null
    private var pendingUnmute: Cancellable? = null
    private var muted = false

    /** Подписывается на [speaking] (`VoiceOutput.speaking`) в [scope]. */
    fun attach(speaking: StateFlow<Boolean>, scope: CoroutineScope): Job = scope.launch {
        speaking.collect { onSpeakingChanged(it) }
    }

    /** Смена признака речи Voice_Output. Можно вызывать с любого потока. */
    fun onSpeakingChanged(speaking: Boolean) = mainThread.post {
        val now = mainThread.now()
        if (speaking) {
            if (speakingSince != null) return@post
            speakingSince = now
            pendingUnmute?.cancel()
            pendingUnmute = null
            setMuted(true)
        } else {
            val since = speakingSince ?: return@post
            speakingSince = null
            lastInterval = GateRules.mutedIntervals(listOf(since..now), tailMs).last()
            scheduleUnmute()
        }
    }

    private fun scheduleUnmute() {
        val interval = lastInterval ?: return
        val delay = (interval.last + 1 - mainThread.now()).coerceAtLeast(0)
        pendingUnmute?.cancel()
        pendingUnmute = mainThread.postDelayed(delay) {
            pendingUnmute = null
            if (speakingSince == null && !GateRules.isMuted(listOf(interval), mainThread.now())) {
                setMuted(false)
            } else if (speakingSince == null) {
                scheduleUnmute()
            }
        }
    }

    private fun setMuted(value: Boolean) {
        if (muted == value) return
        muted = value
        target.setMuted(value)
    }
}
