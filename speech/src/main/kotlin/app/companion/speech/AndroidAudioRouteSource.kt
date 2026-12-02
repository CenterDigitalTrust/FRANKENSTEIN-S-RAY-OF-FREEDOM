package app.companion.speech

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice

/** Режимы `AudioManager`, означающие разговор (5.8). */
fun isCallMode(mode: Int): Boolean = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION

/** Период опроса `AudioManager.getMode()` на API 30, где нет `addOnModeChangedListener` (5.8, Д14). */
internal const val MODE_POLL_INTERVAL_MS = 1_000L

/**
 * [OutputDevice] из `AudioDeviceInfo`: вид по [AudioDeviceKinds], ключ из `getType()`, `getAddress()` и
 * `getProductName()` (конфликт 8). Имя только для показа; пустое, если система его не сообщила.
 */
internal fun AudioDeviceInfo.toOutputDevice(): OutputDevice {
    val name = productName?.toString()?.trim().orEmpty()
    return OutputDevice(AudioDeviceKinds.kind(type), DeviceKey.of(type, address, name), name)
}

/**
 * [AudioRouteSource] на `AudioManager`: подключённые выводы `getDevices(GET_DEVICES_OUTPUTS)`,
 * фактический маршрут речи `getAudioDevicesForAttributes(USAGE_ASSISTANT, CONTENT_TYPE_SPEECH)` (API 33+),
 * `AudioDeviceCallback`, `ACTION_AUDIO_BECOMING_NOISY` и смена аудиорежима. Разрешений не требует:
 * класс Bluetooth не читается, `BLUETOOTH_CONNECT` и `READ_PHONE_STATE` не нужны.
 *
 * Смена аудиорежима: на API 31+ подписка `addOnModeChangedListener`; на API 30 опрос `getMode()` раз в
 * [MODE_POLL_INTERVAL_MS] мс между [start] и [stop], то есть во время Активной_сессии (5.8, Д14).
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

    /** `AudioManager.OnModeChangedListener` (API 31); создаётся только на API 31+. */
    private var modeListener: Any? = null

    /** Последний режим, увиденный опросом на API 30. */
    private var polledMode = AudioManager.MODE_INVALID

    private val modePoll = object : Runnable {
        override fun run() {
            val current = listener ?: return
            val mode = audio.mode
            if (mode != polledMode) {
                polledMode = mode
                current.onModeChanged()
            }
            handler.postDelayed(this, MODE_POLL_INTERVAL_MS)
        }
    }

    override fun connectedOutputs(): List<OutputDevice> =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.toOutputDevice() }

    override fun routeDevices(): List<OutputDevice> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            audio.getAudioDevicesForAttributes(VOICE_ATTRIBUTES).map { it.toOutputDevice() }
        } else {
            // TODO 31.2: на API 30–32 фактического маршрута нет; заменить правилом
            //  AudioOutputClassifier.routeFromConnected(connectedOutputs, answers) (8.3).
            // Временно весь список подключённых выводов: в нём есть встроенный динамик, поэтому
            // маршрут не считается приватным и Подсказки приходят Тихим_уведомлением_подсказки.
            connectedOutputs()
        }

    override fun inCall(): Boolean = isCallMode(audio.mode)

    override fun start(listener: AudioRouteSource.Listener) {
        if (this.listener != null) return
        this.listener = listener
        audio.registerAudioDeviceCallback(deviceCallback, handler)
        // Системная рассылка доставляется и незаэкспортированному приёмнику; ниже API 33 AndroidX
        // вызывает вариант без флага.
        ContextCompat.registerReceiver(
            appContext,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            modeListener = addModeListener()
        } else {
            polledMode = audio.mode
            handler.postDelayed(modePoll, MODE_POLL_INTERVAL_MS)
        }
    }

    override fun stop() {
        if (listener == null) return
        listener = null
        audio.unregisterAudioDeviceCallback(deviceCallback)
        appContext.unregisterReceiver(noisyReceiver)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            removeModeListener()
        } else {
            handler.removeCallbacks(modePoll)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun addModeListener(): AudioManager.OnModeChangedListener {
        val l = AudioManager.OnModeChangedListener { listener?.onModeChanged() }
        audio.addOnModeChangedListener(appContext.mainExecutor, l)
        return l
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun removeModeListener() {
        val l = modeListener as? AudioManager.OnModeChangedListener ?: return
        modeListener = null
        audio.removeOnModeChangedListener(l)
    }
}
