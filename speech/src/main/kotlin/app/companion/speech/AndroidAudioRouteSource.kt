package app.companion.speech

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice

/** Режимы `AudioManager`, означающие разговор (5.8). */
fun isCallMode(mode: Int): Boolean = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION

/**
 * [OutputDevice] из `AudioDeviceInfo`: вид по [AudioDeviceKinds], ключ из `getType()`, `getAddress()` и
 * `getProductName()` (конфликт 8). Имя только для показа; пустое, если система его не сообщила.
 */
internal fun AudioDeviceInfo.toOutputDevice(): OutputDevice {
    val name = productName?.toString()?.trim().orEmpty()
    return OutputDevice(AudioDeviceKinds.kind(type), DeviceKey.of(type, address, name), name)
}

/**
 * [AudioRouteSource] на `AudioManager` (API 33): подключённые выводы `getDevices(GET_DEVICES_OUTPUTS)`,
 * фактический маршрут речи `getAudioDevicesForAttributes(USAGE_ASSISTANT, CONTENT_TYPE_SPEECH)`,
 * `AudioDeviceCallback`, `ACTION_AUDIO_BECOMING_NOISY` и смена аудиорежима. Разрешений не требует:
 * класс Bluetooth не читается, `BLUETOOTH_CONNECT` и `READ_PHONE_STATE` не нужны.
 */
internal class AndroidAudioRouteSource(context: Context) : AudioRouteSource {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var listener: AudioRouteSource.Listener? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            listener?.onDevicesAdded()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val removed = removedDevices.orEmpty().filter { it.isSink }.map { it.toOutputDevice() }
            listener?.onDevicesRemoved(removed)
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) listener?.onBecomingNoisy()
        }
    }

    private val modeListener = AudioManager.OnModeChangedListener { listener?.onModeChanged() }

    override fun connectedOutputs(): List<OutputDevice> =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.toOutputDevice() }

    override fun routeDevices(): List<OutputDevice> =
        audio.getAudioDevicesForAttributes(VOICE_ATTRIBUTES).map { it.toOutputDevice() }

    override fun inCall(): Boolean = isCallMode(audio.mode)

    override fun start(listener: AudioRouteSource.Listener) {
        if (this.listener != null) return
        this.listener = listener
        audio.registerAudioDeviceCallback(deviceCallback, handler)
        // Системная рассылка доставляется и незаэкспортированному приёмнику.
        appContext.registerReceiver(
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            Context.RECEIVER_NOT_EXPORTED,
        )
        audio.addOnModeChangedListener(appContext.mainExecutor, modeListener)
    }

    override fun stop() {
        if (listener == null) return
        listener = null
        audio.unregisterAudioDeviceCallback(deviceCallback)
        appContext.unregisterReceiver(noisyReceiver)
        audio.removeOnModeChangedListener(modeListener)
    }
}
