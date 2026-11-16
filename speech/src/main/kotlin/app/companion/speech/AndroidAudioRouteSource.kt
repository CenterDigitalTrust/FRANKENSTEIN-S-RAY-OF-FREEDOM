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

/** Наушники: проводные, USB, Bluetooth и слуховые аппараты (8.3). */
fun isHeadphoneType(type: Int): Boolean = type in HEADPHONE_TYPES

/** Режимы `AudioManager`, означающие разговор (5.8). */
fun isCallMode(mode: Int): Boolean = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION

private val HEADPHONE_TYPES = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_HEARING_AID,
)

/** [AudioRouteSource] на `AudioManager`: колбэки устройств, `ACTION_AUDIO_BECOMING_NOISY`, смена режима. */
internal class AndroidAudioRouteSource(context: Context) : AudioRouteSource {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var listener: AudioRouteSource.Listener? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            listener?.onDevicesChanged()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            listener?.onDevicesChanged()
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) listener?.onBecomingNoisy()
        }
    }

    private val modeListener = AudioManager.OnModeChangedListener { listener?.onModeChanged() }

    override fun headphonesConnected(): Boolean =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isHeadphoneType(it.type) }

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
