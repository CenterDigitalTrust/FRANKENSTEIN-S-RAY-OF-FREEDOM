package app.companion.speech

import android.content.Context
import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.RouteState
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
 * Voice_Output на Android `TextToSpeech` (5.7, 5.9, 8.1, 8.3–8.9).
 *
 * Уведомлений не показывает и не вибрирует: запасной путь (Тихое_уведомление_подсказки) только
 * в `PrivatePromptOutput`, который получает отсюда [SpeakResult].
 *
 * - Готовность ([readiness]): движок инициализируется при создании не дольше [INIT_TIMEOUT_MS]. Отказ движка,
 *   тайм-аут или отсутствие голоса языка дают [TtsReadiness.UNAVAILABLE] до следующего запуска или смены
 *   языка (8.7). Сменой языка считается вызов [readiness] или [speak] с другим языком; если движок не
 *   инициализировался, он запускается заново с новым пределом 5 с. Поздняя инициализация игнорируется.
 * - [OutputRoute.PRIVATE_ONLY]: неготовый движок — сразу [SpeakResult.Failed] без ожидания (8.9). Перед
 *   запросом фокуса и перед каждым началом или продолжением речи маршрут [route] проверяется снова;
 *   неприватный маршрут — [SpeakResult.RouteLost] (8.3). [onPrivateRouteLost] останавливает речь сразу,
 *   без продолжения и без переключения на другое устройство (8.4).
 * - [OutputRoute.ANY] (вечер, Д9): ждёт инициализации не дольше [INIT_WAIT_MS]; отключение наушников
 *   речь не прерывает.
 * - Громкость и скорость берутся из [preferences] в начале каждой речи (8.5, 8.6).
 * - Временная потеря аудиофокуса ставит речь на паузу с запоминанием начала текущего слова; после возврата
 *   фокуса остаток произносится сразу (5.9). Окончательная потеря или отказ в фокусе — [SpeakResult.Failed].
 * - Ошибка синтеза — [SpeakResult.Failed], речь не повторяется (8.8).
 * - Речь не началась за [START_TIMEOUT_MS] — [SpeakResult.NotStarted] (10.13).
 * - [speaking] и [gate] узнают о начале и конце звука: распознавание молчит на время речи и 500 мс после (8.2).
 * - Работает без Activity, поэтому и при выключенном экране, пока жив процесс сервиса (5.7).
 *
 * Новая речь прерывает текущую (та завершается [SpeakResult.Failed]); [stop] — то же без новой речи.
 */
class TtsVoiceOutput(
    private val engine: TtsEngine,
    private val focus: AudioFocus,
    private val preferences: VoicePreferences,
    /** Фактический маршрут вывода речи; читается на главном потоке (конфликт 8). */
    private val route: () -> RouteState,
    private val mainThread: MainThread,
    private val gate: RecognitionGate? = null,
) : VoiceOutput {

    constructor(
        context: Context,
        preferences: VoicePreferences,
        route: () -> RouteState,
        gate: RecognitionGate? = null,
    ) : this(
        engine = AndroidTtsEngine(context),
        focus = AndroidAudioFocus(context),
        preferences = preferences,
        route = route,
        mainThread = HandlerMainThread(),
        gate = gate,
    )

    private enum class EngineState { INITIALIZING, READY, FAILED }

    private class Utterance(
        val text: String,
        val language: Language,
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

    // Состояние меняется только на главном потоке; volatile-поля читает readiness с любого потока.
    @Volatile
    private var engineState = EngineState.INITIALIZING

    /** Язык, под который настроен движок; `null` — язык ещё не выбирался. */
    @Volatile
    private var language: Language? = null

    /** Есть ли голос для [language]; `null` — ещё не проверено (движок не готов). */
    @Volatile
    private var voiceAvailable: Boolean? = null

    private var initGeneration = 0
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
            chunkOwner(utteranceId)?.let(::fail)
        }
    }

    private val focusListener: (FocusChange) -> Unit = { change -> mainThread.post { onFocusChange(change) } }

    init {
        mainThread.post { startInit() }
    }

    override fun readiness(language: Language): TtsReadiness {
        if (ttsLocaleTag(language) == null) return TtsReadiness.UNAVAILABLE
        if (language != this.language) mainThread.post { selectLanguage(language) }
        if (language != this.language) {
            // Смена языка применяется на главном потоке; до этого движок для языка ещё не готов.
            val firstFailed = this.language == null && engineState == EngineState.FAILED
            return if (firstFailed) TtsReadiness.UNAVAILABLE else TtsReadiness.INITIALIZING
        }
        return when (engineState) {
            EngineState.INITIALIZING -> TtsReadiness.INITIALIZING
            EngineState.FAILED -> TtsReadiness.UNAVAILABLE
            EngineState.READY -> if (voiceAvailable == true) TtsReadiness.READY else TtsReadiness.UNAVAILABLE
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
        current?.let(::fail)
    }

    /**
     * Приватный маршрут пропал (отключение наушников, `ACTION_AUDIO_BECOMING_NOISY`, маршрут стал неприватным).
     * Речь [OutputRoute.PRIVATE_ONLY] останавливается сразу (`TextToSpeech.stop()`), не продолжается
     * и не переключается на другое устройство; `speak` возвращает [SpeakResult.RouteLost] (8.4).
     * Речь [OutputRoute.ANY] не прерывается (Д9).
     */
    fun onPrivateRouteLost() = mainThread.post {
        val u = current ?: return@post
        if (u.route == OutputRoute.PRIVATE_ONLY) finish(u, SpeakResult.RouteLost)
    }

    /** Останавливает речь и освобождает движок. После вызова объект не используется. */
    fun release() = mainThread.post {
        current?.let(::fail)
        initGeneration++
        initTimer?.cancel()
        initTimer = null
        engineState = EngineState.FAILED
        engine.shutdown()
    }

    private fun startInit() {
        val generation = ++initGeneration
        voiceAvailable = null
        engineState = EngineState.INITIALIZING
        initTimer?.cancel()
        initTimer = mainThread.postDelayed(INIT_TIMEOUT_MS) { onInit(generation, false) }
        engine.init(listener) { ok -> mainThread.post { onInit(generation, ok) } }
    }

    /** Применяет Выбранный_язык. Смена языка после отказа или тайм-аута запускает инициализацию заново (8.7). */
    private fun selectLanguage(lang: Language) {
        if (lang == language) return
        val tag = ttsLocaleTag(lang) ?: return
        val first = language == null
        when (engineState) {
            EngineState.INITIALIZING -> voiceAvailable = null
            EngineState.READY -> voiceAvailable = engine.setLanguage(tag)
            EngineState.FAILED -> if (!first) {
                engine.shutdown()
                startInit()
            }
        }
        language = lang
    }

    private fun onInit(generation: Int, ok: Boolean) {
        if (generation != initGeneration || engineState != EngineState.INITIALIZING) return
        initTimer?.cancel()
        initTimer = null
        if (ok) {
            voiceAvailable = language?.let { lang -> ttsLocaleTag(lang)?.let(engine::setLanguage) }
            engineState = EngineState.READY
        } else {
            engineState = EngineState.FAILED
        }
        val u = current ?: return
        if (u.prepared) return
        if (ok) prepare(u) else fail(u)
    }

    private fun begin(u: Utterance) {
        if (!u.cont.isActive) return
        current?.let(::fail)
        current = u
        val raw = preferences.current()
        u.params = VoiceParams(VoiceSettings.volume(raw.volumePercent), VoiceSettings.rate(raw.rate))
        u.startTimer = mainThread.postDelayed(START_TIMEOUT_MS) {
            if (!u.started) finish(u, SpeakResult.NotStarted)
        }
        if (ttsLocaleTag(u.language) == null) return fail(u)
        selectLanguage(u.language)
        when (engineState) {
            EngineState.READY -> prepare(u)
            EngineState.FAILED -> fail(u)
            // Для PRIVATE_ONLY неготовый движок — сразу тихое уведомление в PrivatePromptOutput (8.9).
            EngineState.INITIALIZING -> if (u.route == OutputRoute.PRIVATE_ONLY) {
                fail(u)
            } else {
                u.initWaitTimer = mainThread.postDelayed(INIT_WAIT_MS) {
                    if (current === u && !u.prepared) fail(u)
                }
            }
        }
    }

    private fun prepare(u: Utterance) {
        u.prepared = true
        u.initWaitTimer?.cancel()
        if (voiceAvailable != true) return fail(u)
        if (routeLost(u)) return
        when (focus.request(focusListener)) {
            FocusRequestResult.GRANTED -> {
                u.focusHeld = true
                say(u)
            }
            FocusRequestResult.DELAYED -> {
                u.focusHeld = true
                u.waitingFocus = true
            }
            FocusRequestResult.FAILED -> fail(u)
        }
    }

    private fun say(u: Utterance) {
        if (routeLost(u)) return
        val id = "companion-tts-${++nextId}"
        u.chunkId = id
        u.chunkBase = u.resumeFrom
        val accepted = engine.speak(
            text = u.text.substring(u.chunkBase),
            utteranceId = id,
            volume = u.params.volumePercent / 100f,
            rate = u.params.rate,
        )
        if (!accepted && current === u && u.chunkId == id) fail(u)
    }

    /** Для [OutputRoute.PRIVATE_ONLY] при неприватном маршруте завершает [u] с RouteLost (8.3). */
    private fun routeLost(u: Utterance): Boolean {
        if (u.route != OutputRoute.PRIVATE_ONLY || route() is RouteState.Private) return false
        finish(u, SpeakResult.RouteLost)
        return true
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
            FocusChange.LOSS -> fail(u)
        }
    }

    private fun chunkOwner(id: String): Utterance? = current?.takeIf { it.chunkId == id }

    private fun fail(u: Utterance) {
        finish(u, SpeakResult.Failed)
    }

    /** Завершает [u], если она текущая; [result] `null` — продолжение не возобновляется (отмена корутины). */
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
        /** Предел инициализации движка после запуска или смены языка (8.7). */
        const val INIT_TIMEOUT_MS = 5_000L

        /** Сколько речь [OutputRoute.ANY] ждёт инициализации движка. */
        const val INIT_WAIT_MS = 1_000L

        /** Речь не началась за это время — NotStarted (10.13). */
        const val START_TIMEOUT_MS = 3_000L
    }
}
