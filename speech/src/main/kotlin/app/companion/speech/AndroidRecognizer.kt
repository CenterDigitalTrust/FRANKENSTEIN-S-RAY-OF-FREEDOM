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
 * [Recognizer] на `SpeechRecognizer.createOnDeviceSpeechRecognizer` (API 31+): аудио и текст не покидают устройство (7.1).
 * Сегментированный сеанс (API 33) не обрывает распознавание на каждой паузе (конфликт 3 дизайна); ниже API 33
 * сеанс заканчивается на паузе и перезапускается движком.
 * Текст результатов передаётся слушателю и больше нигде не сохраняется и не журналируется.
 *
 * На API 30 офлайн-распознавателя нет. Пока раскрытие облачного распознавания не добавлено в согласие (31.3),
 * стандартный распознаватель не создаётся: [start] сообщает [RecognizerErrorKind.LANGUAGE_UNAVAILABLE],
 * и движок показывает, что распознавание для языка недоступно. Аудио при этом не записывается.
 */
internal class AndroidRecognizer(context: Context) : Recognizer {
    // TODO 31.3: выбор распознавателя по версии: API 33+ и API 31–32 при isOnDeviceRecognitionAvailable —
    //  createOnDeviceSpeechRecognizer; иначе (всегда на API 30) createSpeechRecognizer с EXTRA_PREFER_OFFLINE
    //  и раскрытием в согласии (7.8, 7.9, 1.14).
    private val recognizer: SpeechRecognizer? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null

    private val handler = Handler(Looper.getMainLooper())

    override fun start(localeTag: String, listener: RecognizerListener) {
        val sr = recognizer
        if (sr == null) {
            // Не из start(): движок обрабатывает ошибку как обычный колбэк распознавателя.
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
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putExtra(
                        RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                        RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                    )
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, SEGMENTED_SESSION_MS)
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
