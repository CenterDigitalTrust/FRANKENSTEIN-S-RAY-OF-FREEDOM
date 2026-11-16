package app.companion.speech

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Атрибуты звука Подсказок: голосовой помощник, речь (дизайн, раздел «Голос и речь»). */
internal val VOICE_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANT)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

/**
 * [TtsEngine] на Android `TextToSpeech`. Звук идёт по обычной маршрутизации Android: при подключённых
 * наушниках — в наушники (8.3). Текст Подсказок не журналируется.
 */
internal class AndroidTtsEngine(context: Context) : TtsEngine {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null

    override fun init(listener: TtsListener, onReady: (Boolean) -> Unit) {
        val engine = TextToSpeech(appContext) { status -> onReady(status == TextToSpeech.SUCCESS) }
        engine.setAudioAttributes(VOICE_ATTRIBUTES)
        engine.setOnUtteranceProgressListener(Adapter(listener))
        tts = engine
    }

    override fun setLanguage(localeTag: String): Boolean {
        val engine = tts ?: return false
        return engine.setLanguage(Locale.forLanguageTag(localeTag)) >= TextToSpeech.LANG_AVAILABLE
    }

    override fun speak(text: String, utteranceId: String, volume: Float, rate: Float): Boolean {
        val engine = tts ?: return false
        engine.setSpeechRate(rate)
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f)) }
        return engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId) == TextToSpeech.SUCCESS
    }

    override fun stop() {
        tts?.stop()
    }

    override fun shutdown() {
        tts?.shutdown()
        tts = null
    }

    private class Adapter(private val listener: TtsListener) : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = listener.onStart(utteranceId)

        override fun onDone(utteranceId: String) = listener.onDone(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) = listener.onError(utteranceId)

        override fun onError(utteranceId: String, errorCode: Int) = listener.onError(utteranceId)

        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) =
            listener.onRangeStart(utteranceId, start)

        // Остановка вызвана нами (пауза или stop); идентификатор фрагмента уже сброшен.
        override fun onStop(utteranceId: String, interrupted: Boolean) = Unit
    }
}
