package app.companion.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * [Recognizer] с выбором реализации по версии Android (7.1, 7.8, 7.9, Д14):
 * - API 33+ — `createOnDeviceSpeechRecognizer` с сегментированным сеансом (конфликт 3 дизайна);
 * - API 31–32 — `createOnDeviceSpeechRecognizer`, если `isOnDeviceRecognitionAvailable`, иначе
 *   `createSpeechRecognizer` с `EXTRA_PREFER_OFFLINE`;
 * - API 30 — `createSpeechRecognizer` с `EXTRA_PREFER_OFFLINE` (облачный fallback раскрыт в согласии 1.14).
 * Текст результатов передаётся слушателю и больше нигде не сохраняется и не журналируется.
 */
internal class AndroidRecognizer(context: Context) : Recognizer {
    private val recognizer: SpeechRecognizer? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ->
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else -> SpeechRecognizer.createSpeechRecognizer(context)
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun start(localeTag: String, listener: RecognizerListener) {
        val sr = recognizer
        if (sr == null) {
            handler.post { listener.onError(RecognizerErrorKind.LANGUAGE_UNAVAILABLE) }
            return
        }
        sr.setRecognitionListener(Adapter(listener))
        sr.startListening(recognitionIntent(localeTag))
    }

    override fun cancel() {
        recognizer?.cancel()
    }

    override fun destroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
    }

    private class Adapter(private val listener: RecognizerListener) : RecognitionListener {
        override fun onPartialResults(partialResults: Bundle?) {
            firstResult(partialResults)?.let(listener::onPartial)
        }

        override fun onResults(results: Bundle?) {
            firstResult(results)?.let(listener::onFinal)
            listener.onSessionEnded()
        }

        // Вызываются только на API 33+ (сегментированный сеанс).
        override fun onSegmentResults(segmentResults: Bundle) {
            firstResult(segmentResults)?.let(listener::onFinal)
        }

        override fun onEndOfSegmentedSession() = listener.onSessionEnded()

        override fun onRmsChanged(rmsdB: Float) = listener.onRms(rmsdB)

        override fun onError(error: Int) = listener.onError(errorKindOf(error))

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        private fun firstResult(bundle: Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
    }

    companion object {
        /** Длина сегментированного сеанса; после него распознаватель перезапускается сразу. */
        private const val SEGMENTED_SESSION_MS = 10 * 60 * 1000L

        fun recognitionIntent(localeTag: String): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putExtra(
                        RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                        RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                    )
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, SEGMENTED_SESSION_MS)
                } else {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }
    }
}

/** Разбор кода ошибки `SpeechRecognizer` (конфликт 3 дизайна, 5.8, 7.4). */
fun errorKindOf(code: Int): RecognizerErrorKind = when (code) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> RecognizerErrorKind.NORMAL_END
    SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> RecognizerErrorKind.MIC_BUSY
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
        RecognizerErrorKind.LANGUAGE_UNAVAILABLE
    else -> RecognizerErrorKind.FAILURE
}
