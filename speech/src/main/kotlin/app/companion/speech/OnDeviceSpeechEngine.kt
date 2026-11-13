package app.companion.speech

import android.content.Context
import app.companion.core.model.Language
import app.companion.core.speech.RecognizerRetryPolicy
import app.companion.core.speech.SpeechEngine
import app.companion.core.speech.SpeechStatus
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Цель [RecognitionGate]: остановить приём на время речи Voice_Output (8.2). */
fun interface MutableRecognition {
    fun setMuted(muted: Boolean)
}

/**
 * Офлайн-распознавание речи на `SpeechRecognizer.createOnDeviceSpeechRecognizer` (7.1–7.6).
 *
 * - Фрагменты: непустые, выдаются сразу из промежуточных и окончательных результатов (7.2). Без буфера повтора:
 *   текст не хранится и не журналируется (6.6, 6.9).
 * - Громкость: `onRmsChanged` того же распознавателя (конфликт 1 дизайна).
 * - Непрерывность: перезапуск сразу после окончания сеанса; NO_MATCH и SPEECH_TIMEOUT — штатное окончание
 *   (конфликт 3). Сбои перезапускаются по [RecognizerRetryPolicy], после 3 подряд — TEMPORARILY_UNAVAILABLE
 *   до конца сессии (7.3, 7.5).
 * - Занятый микрофон — MIC_BUSY и новые попытки каждые [MIC_BUSY_RETRY_MS] мс (5.8).
 *
 * Сессия начинается с [start] после [stop] или со сменой языка; [start] после [pause] того же языка
 * продолжает сессию без сброса счётчика неудач. Все вызовы распознавателя идут через [mainThread].
 */
class OnDeviceSpeechEngine(
    private val recognizerFactory: () -> Recognizer,
    private val mainThread: MainThread,
    private val retryPolicy: RecognizerRetryPolicy = RecognizerRetryPolicy(),
) : SpeechEngine, MutableRecognition {

    constructor(context: Context) : this(
        recognizerFactory = { AndroidRecognizer(context.applicationContext) },
        mainThread = HandlerMainThread(),
    )

    private val _fragments = MutableSharedFlow<String>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val fragments: Flow<String> = _fragments.asSharedFlow()

    private val _rms = MutableSharedFlow<Float>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val rms: Flow<Float> = _rms.asSharedFlow()

    private val _status = MutableStateFlow(SpeechStatus.PAUSED)
    override val status: StateFlow<SpeechStatus> = _status.asStateFlow()

    // Состояние меняется только на главном потоке.
    private var recognizer: Recognizer? = null
    private var localeTag: String? = null
    private var language: Language? = null
    private var userPaused = false
    private var muted = false
    private var gaveUp = false
    private var languageUnavailable = false
    private var micBusy = false
    private var generation = 0
    private var pendingRestart: Cancellable? = null
    private val assembler = FragmentAssembler()

    override fun start(language: Language) = mainThread.post {
        if (this.language != language) {
            retryPolicy.reset()
            gaveUp = false
            languageUnavailable = false
            micBusy = false
            this.language = language
            localeTag = recognizerLocaleTag(language)
            if (localeTag == null) languageUnavailable = true
        }
        userPaused = false
        listen()
    }

    override fun pause() = mainThread.post {
        userPaused = true
        halt()
        publishStatus()
    }

    override fun stop() = mainThread.post {
        language = null
        localeTag = null
        userPaused = false
        micBusy = false
        halt()
        destroyRecognizer()
        _status.value = SpeechStatus.PAUSED
    }

    /** Вызывается [RecognitionGate]: `cancel()` на время речи, повторный запуск после хвоста 500 мс (8.2). */
    override fun setMuted(muted: Boolean) = mainThread.post {
        if (this.muted == muted) return@post
        this.muted = muted
        if (muted) {
            halt()
            publishStatus()
        } else {
            listen()
        }
    }

    private fun canListen(): Boolean =
        localeTag != null && !userPaused && !muted && !gaveUp && !languageUnavailable

    private fun listen() {
        cancelPendingRestart()
        if (!canListen()) {
            publishStatus()
            return
        }
        val r = recognizer ?: recognizerFactory().also { recognizer = it }
        val gen = ++generation
        assembler.reset()
        r.start(localeTag!!, ListenerFor(gen))
        publishStatus()
    }

    /** Останавливает приём: отложенный перезапуск отменён, поздние колбэки игнорируются. */
    private fun halt() {
        cancelPendingRestart()
        generation++
        assembler.reset()
        recognizer?.cancel()
    }

    private fun destroyRecognizer() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun cancelPendingRestart() {
        pendingRestart?.cancel()
        pendingRestart = null
    }

    private fun scheduleListen(delayMs: Long) {
        cancelPendingRestart()
        pendingRestart = if (delayMs <= 0) {
            listen()
            null
        } else {
            mainThread.postDelayed(delayMs) {
                pendingRestart = null
                listen()
            }
        }
    }

    private fun publishStatus() {
        _status.value = when {
            languageUnavailable -> SpeechStatus.UNAVAILABLE_LANGUAGE
            gaveUp -> SpeechStatus.TEMPORARILY_UNAVAILABLE
            localeTag == null || userPaused || muted -> SpeechStatus.PAUSED
            micBusy -> SpeechStatus.MIC_BUSY
            else -> SpeechStatus.ACTIVE
        }
    }

    private fun emit(fragment: String?) {
        if (fragment.isNullOrBlank()) return
        retryPolicy.onSuccess()
        _fragments.tryEmit(fragment)
    }

    private fun markAlive() {
        if (micBusy) {
            micBusy = false
            publishStatus()
        }
    }

    private fun handleError(kind: RecognizerErrorKind) {
        generation++
        assembler.reset()
        when (val action = decideAfterError(kind, retryPolicy)) {
            is EngineAction.Restart -> {
                if (action.recreate) destroyRecognizer()
                scheduleListen(action.afterMs)
            }
            is EngineAction.WaitForMic -> {
                micBusy = true
                destroyRecognizer()
                publishStatus()
                scheduleListen(action.retryMs)
            }
            EngineAction.LanguageUnavailable -> {
                languageUnavailable = true
                destroyRecognizer()
                publishStatus()
            }
            EngineAction.GiveUp -> {
                gaveUp = true
                destroyRecognizer()
                publishStatus()
            }
        }
    }

    /** Колбэки одного запуска; после [halt] или нового запуска они устаревают и игнорируются. */
    private inner class ListenerFor(private val gen: Int) : RecognizerListener {
        private fun current() = gen == generation

        override fun onPartial(text: String) {
            if (!current()) return
            markAlive()
            emit(assembler.partial(text))
        }

        override fun onFinal(text: String) {
            if (!current()) return
            markAlive()
            emit(assembler.final(text))
        }

        override fun onRms(rmsDb: Float) {
            if (!current()) return
            markAlive()
            _rms.tryEmit(rmsDb)
        }

        override fun onSessionEnded() {
            if (!current()) return
            listen()
        }

        override fun onError(kind: RecognizerErrorKind) {
            if (!current()) return
            handleError(kind)
        }
    }
}
