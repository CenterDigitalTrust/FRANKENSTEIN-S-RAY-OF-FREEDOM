package app.companion.speech

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Источник состояния аудиовывода. Методы вызываются только с главного потока. */
interface AudioRouteSource {
    /** События могут приходить с любого потока. */
    interface Listener {
        /** Подключено или отключено устройство вывода. */
        fun onDevicesChanged()

        /** `ACTION_AUDIO_BECOMING_NOISY`: звук вот-вот уйдёт на встроенный динамик. */
        fun onBecomingNoisy()

        /** Сменился режим `AudioManager` (звонок). */
        fun onModeChanged()
    }

    fun headphonesConnected(): Boolean

    /** Идёт телефонный звонок или VoIP-разговор (`MODE_IN_CALL`, `MODE_IN_COMMUNICATION`). */
    fun inCall(): Boolean

    fun start(listener: Listener)

    fun stop()
}

/**
 * Следит за наушниками и звонком (8.3, 8.4, 5.8).
 *
 * Пока наушники подключены, Android сам направляет звук Подсказок только в них (8.3). Когда наушники
 * отключаются (`ACTION_AUDIO_BECOMING_NOISY` или исчезновение устройства), монитор сразу вызывает
 * [onHeadphonesLost] — обычно `TtsVoiceOutput.onPrivateRouteLost()`: текущая Подсказка прекращается
 * и не продолжается через динамик, речь `ANY` не прерывается (8.4). Признак звонка [inCall] определяется без `READ_PHONE_STATE` (5.8).
 */
class AudioRouteMonitor(
    private val source: AudioRouteSource,
    private val mainThread: MainThread,
    private val onHeadphonesLost: () -> Unit,
) {
    constructor(context: Context, onHeadphonesLost: () -> Unit) :
        this(AndroidAudioRouteSource(context), HandlerMainThread(), onHeadphonesLost)

    private val _headphonesConnected = MutableStateFlow(false)
    val headphonesConnected: StateFlow<Boolean> = _headphonesConnected.asStateFlow()

    private val _inCall = MutableStateFlow(false)
    val inCall: StateFlow<Boolean> = _inCall.asStateFlow()

    private var running = false

    private val listener = object : AudioRouteSource.Listener {
        override fun onDevicesChanged() = mainThread.post { if (running) refreshHeadphones() }

        override fun onBecomingNoisy() = mainThread.post {
            if (!running) return@post
            onHeadphonesLost()
            _headphonesConnected.value = source.headphonesConnected()
        }

        override fun onModeChanged() = mainThread.post { if (running) _inCall.value = source.inCall() }
    }

    fun start() = mainThread.post {
        if (running) return@post
        running = true
        source.start(listener)
        _headphonesConnected.value = source.headphonesConnected()
        _inCall.value = source.inCall()
    }

    fun stop() = mainThread.post {
        if (!running) return@post
        running = false
        source.stop()
    }

    private fun refreshHeadphones() {
        val was = _headphonesConnected.value
        val now = source.headphonesConnected()
        _headphonesConnected.value = now
        if (was && !now) onHeadphonesLost()
    }
}
