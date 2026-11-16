package app.companion.speech

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * [AudioFocus] на `AudioFocusRequest` с `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` (5.9).
 * Отложенный фокус разрешён; при приглушении речь ставится на паузу, а не звучит тише.
 */
internal class AndroidAudioFocus(context: Context) : AudioFocus {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var request: AudioFocusRequest? = null

    override fun request(onChange: (FocusChange) -> Unit): FocusRequestResult {
        abandon()
        val newRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(VOICE_ATTRIBUTES)
            .setAcceptsDelayedFocusGain(true)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> focusChangeOf(change)?.let(onChange) }, handler)
            .build()
        request = newRequest
        return when (audio.requestAudioFocus(newRequest)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> FocusRequestResult.GRANTED
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> FocusRequestResult.DELAYED
            else -> {
                request = null
                FocusRequestResult.FAILED
            }
        }
    }

    override fun abandon() {
        request?.let(audio::abandonAudioFocusRequest)
        request = null
    }

    private fun focusChangeOf(change: Int): FocusChange? = when (change) {
        AudioManager.AUDIOFOCUS_GAIN -> FocusChange.GAIN
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
            FocusChange.TRANSIENT_LOSS
        AudioManager.AUDIOFOCUS_LOSS -> FocusChange.LOSS
        else -> null
    }
}
