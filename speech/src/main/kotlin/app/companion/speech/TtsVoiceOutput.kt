package app.companion.speech

import android.content.Context
import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import app.companion.core.speech.VoiceOutput
import app.companion.core.speech.VoiceSettings
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Тег локали голоса для Выбранного_языка; `null` — язык не поддерживается. */
fun ttsLocaleTag(language: Language): String? = recognizerLocaleTag(language)

/**
 * Voice_Output на Android `TextToSpeech` (8.1, 8.5–8.8, 5.7, 5.9).
 *
 * - Движок инициализируется сразу при создании, не дольше [INIT_TIMEOUT_MS]; после тайм-аута или отказа
 *   каждая Подсказка показывается текстовым уведомлением (8.7). Подсказка, пришедшая во время инициализации,
 *   ждёт не дольше [INIT_WAIT_MS], чтобы уведомление появилось в пределах 2 с.
 * - Нет голоса для языка или ошибка синтеза — уведомление с полным текстом, без повторной речи (8.7, 8.8).
 * - Громкость и скорость берутся из [preferences] в начале каждой Подсказки (8.5, 8.6).
 * - Временная потеря аудиофокуса ставит речь на паузу с запоминанием начала текущего слова; после возврата
 *   фокуса остаток произносится сразу (5.9). Окончательная потеря — уведомление с текстом.
 * - Речь не началась за [START_TIMEOUT_MS] — [SpeakResult.NotStarted] (10.13).
 * - [speaking] и [gate] узнают о начале и конце звука: распознавание молчит на время речи и 500 мс после (8.2).
 * - Работает без Activity, поэтому и при выключенном экране, пока жив процесс сервиса (5.7).
 *
 * Новая Подсказка прерывает текущую (та завершается `Failed(false)`). [stop] — то же без новой Подсказки;
 * его вызывает [AudioRouteMonitor] при отключении наушников, и прерванная речь не продолжается (8.4).
 */
class TtsVoiceOutput(
    private val engine: TtsEngine,
    private val focus: AudioFocus,
    private val fallback: PromptFallbackNotifier,
    private val preferences: VoicePreferences,
    private val mainThread: MainThread,
    private val gate: RecognitionGate? = null,
) : VoiceOutput {

    constructor(
        context: Context,
        preferences: VoicePreferences,
        fallback: PromptFallbackNotifier,
        gate: RecognitionGate? = null,
    ) : this(
        engine = AndroidTtsEngine(context),
        focus = AndroidAudioFocus(context),
        fallback = fallback,
        preferences = preferences,
        mainThread = HandlerMainThread(),
        gate = gate,
    )

    private enum class EngineState { INITIALIZING, READY, UNAVAILABLE }

    private class Utterance(
        val text: String,
        val language: Language,
        // Пока не влияет на вывод: остановка только речи PRIVATE_ONLY и RouteLost — задача 22.4.
        val route: OutputRoute,
        val cont: CancellableContinuation<SpeakResult>,
    ) {
        var params = VoiceParams(VoiceSettings.DEFAULT_VOLUME, VoiceSettings.DEFAULT_RATE)
        var prepared = false
        var focusHeld = false
        var waitingFocus = false
        var paused = false
        var started = false
        var chunkId: String? = null
        var chunkBase = 0
        var resumeFrom = 0
        var startTimer: Cancellable? = null
        var initWaitTimer: Cancellable? = null
    }

    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    // Состояние меняется только на главном потоке; engineState читает readiness с любого потока.
    @Volatile
    private var engineState = EngineState.INITIALIZING
    private var initTimer: Cancellable? = null
    private var current: Utterance? = null
    private var nextId = 0

    private val listener = object : TtsListener {
        override fun onStart(utteranceId: String) = mainThread.post { onChunkStart(utteranceId) }
        override fun onRangeStart(utteranceId: String, start: Int) = mainThread.post {
            chunkOwner(utteranceId)?.let { it.resumeFrom = (it.chunkBase + start).coerceIn(0, it.text.length) }
        }
        override fun onDone(utteranceId: String) = mainThread.post {
            chunkOwner(utteranceId)?.let { finish(it, SpeakResult.Completed) }
        }
        override fun onError(utteranceId: String) = mainThread.post {
            chunkOwner(utteranceId)?.let(::showFallback)
        }
    }

    private val focusListener: (FocusChange) -> Unit = { change -> mainThread.post { onFocusChange(change) } }

    init {
        mainThread.post {
            initTimer = mainThread.postDelayed(INIT_TIMEOUT_MS) { onInit(false) }
            engine.init(listener) { ok -> mainThread.post { onInit(ok) } }
        }
    }

    override fun readiness(language: Language): TtsReadiness {
        if (ttsLocaleTag(language) == null) return TtsReadiness.UNAVAILABLE
        return when (engineState) {
            EngineState.INITIALIZING -> TtsReadiness.INITIALIZING
            EngineState.READY -> TtsReadiness.READY
            EngineState.UNAVAILABLE -> TtsReadiness.UNAVAILABLE
        }
    }

    override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult {
        if (text.isBlank()) return SpeakResult.Completed
        return suspendCancellableCoroutine { cont ->
            val u = Utterance(text, language, route, cont)
            cont.invokeOnCancellation { mainThread.post { finish(u, null) } }
            mainThread.post { begin(u) }
        }
    }

    override fun stop() = mainThread.post {
        current?.let { finish(it, SpeakResult.Failed) }
    }

    /** Останавливает речь и освобождает движок. После вызова объект не используется. */
    fun release() = mainThread.post {
        current?.let { finish(it, SpeakResult.Failed) }
        initTimer?.cancel()
        engineState = EngineState.UNAVAILABLE
        engine.shutdown()
    }

    private fun begin(u: Utterance) {
        if (!u.cont.isActive) return
        current?.let { finish(it, SpeakResult.Failed) }
        current = u
        val raw = preferences.current()
        u.params = VoiceParams(VoiceSettings.volume(raw.volumePercent), VoiceSettings.rate(raw.rate))
        u.startTimer = mainThread.postDelayed(START_TIMEOUT_MS) {
            if (!u.started) finish(u, SpeakResult.NotStarted)
        }
        if (ttsLocaleTag(u.language) == null) return showFallback(u)
        when (engineState) {
            EngineState.READY -> prepare(u)
            EngineState.UNAVAILABLE -> showFallback(u)
            EngineState.INITIALIZING -> u.initWaitTimer = mainThread.postDelayed(INIT_WAIT_MS) {
                if (current === u && !u.prepared) showFallback(u)
            }
        }
    }

    private fun onInit(ok: Boolean) {
        if (engineState != EngineState.INITIALIZING) return
        initTimer?.cancel()
        initTimer = null
        engineState = if (ok) EngineState.READY else EngineState.UNAVAILABLE
        val u = current ?: return
        if (u.prepared) return
        if (ok) prepare(u) else showFallback(u)
    }

    private fun prepare(u: Utterance) {
        u.prepared = true
        u.initWaitTimer?.cancel()
        val tag = ttsLocaleTag(u.language) ?: return showFallback(u)
        if (!engine.setLanguage(tag)) return showFallback(u)
        when (focus.request(focusListener)) {
            FocusRequestResult.GRANTED -> {
                u.focusHeld = true
                say(u)
            }
            FocusRequestResult.DELAYED -> {
                u.focusHeld = true
                u.waitingFocus = true
            }
            FocusRequestResult.FAILED -> finish(u, SpeakResult.NotStarted)
        }
    }

    private fun say(u: Utterance) {
        val id = "companion-tts-${++nextId}"
        u.chunkId = id
        u.chunkBase = u.resumeFrom
        val accepted = engine.speak(
            text = u.text.substring(u.chunkBase),
            utteranceId = id,
            volume = u.params.volumePercent / 100f,
            rate = u.params.rate,
        )
        if (!accepted && current === u && u.chunkId == id) showFallback(u)
    }

    private fun onChunkStart(id: String) {
        val u = chunkOwner(id) ?: return
        u.started = true
        u.startTimer?.cancel()
        setSpeaking(true)
    }

    private fun onFocusChange(change: FocusChange) {
        val u = current ?: return
        when (change) {
            FocusChange.GAIN -> when {
                u.waitingFocus -> {
                    u.waitingFocus = false
                    say(u)
                }
                u.paused -> {
                    u.paused = false
                    say(u)
                }
            }
            FocusChange.TRANSIENT_LOSS -> if (u.chunkId != null) {
                u.paused = true
                u.chunkId = null
                engine.stop()
                setSpeaking(false)
            }
            FocusChange.LOSS -> showFallback(u)
        }
    }

    private fun chunkOwner(id: String): Utterance? = current?.takeIf { it.chunkId == id }

    private fun showFallback(u: Utterance) {
        if (!finish(u, null)) return
        // До задач 22.4 и 22.6 уведомление показывает ещё TtsVoiceOutput; затем запасной путь только в PrivatePromptOutput.
        runCatching { fallback.show(u.text, u.language) }
        if (u.cont.isActive) u.cont.resume(SpeakResult.Failed)
    }

    /** Завершает [u], если она текущая; [result] `null` — продолжение не возобновляется здесь. */
    private fun finish(u: Utterance, result: SpeakResult?): Boolean {
        if (current !== u) return false
        current = null
        u.startTimer?.cancel()
        u.initWaitTimer?.cancel()
        if (u.chunkId != null) engine.stop()
        u.chunkId = null
        if (u.focusHeld) focus.abandon()
        u.focusHeld = false
        setSpeaking(false)
        if (result != null && u.cont.isActive) u.cont.resume(result)
        return true
    }

    private fun setSpeaking(value: Boolean) {
        if (_speaking.value == value) return
        _speaking.value = value
        gate?.onSpeakingChanged(value)
    }

    companion object {
        /** Предел инициализации движка (8.7). */
        const val INIT_TIMEOUT_MS = 5_000L

        /** Сколько Подсказка ждёт инициализации: начало речи ≤ 1 с (8.1) или уведомление ≤ 2 с (8.7). */
        const val INIT_WAIT_MS = 1_000L

        /** Речь не началась за это время — NotStarted (10.13). */
        const val START_TIMEOUT_MS = 3_000L
    }
}
