package app.companion.core

import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import app.companion.core.speech.VoiceOutput
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Исход одного вызова [FakeVoiceOutput.speak]: [result] через [speechMs] мс «звука».
 * `speechMs = 0` — звука не было (ошибка до начала речи); для [SpeakResult.NotStarted] звука не бывает,
 * вызов ждёт [FakeVoiceOutput.START_TIMEOUT_MS].
 */
data class SpeakScript(val result: SpeakResult, val speechMs: Long = FakeVoiceOutput.DEFAULT_SPEECH_MS)

/**
 * Программируемый [VoiceOutput] (Property 70). Исходы берутся из очереди [enqueue] по одному на вызов,
 * при пустой очереди — [default]. [speaking] равно `true` только во время «звука» исхода; задержки идут
 * через `delay`, поэтому в `runTest` время виртуальное. [now] даёт отметку вызова в мс (обычно `currentTime`).
 */
class FakeVoiceOutput(
    var default: SpeakScript = SpeakScript(SpeakResult.Completed),
    var readinessFor: (Language) -> TtsReadiness = { TtsReadiness.READY },
    private val now: () -> Long = { 0L },
) : VoiceOutput {
    data class Call(val text: String, val language: Language, val route: OutputRoute, val atMs: Long)

    private val lock = Any()
    private val queue = ArrayDeque<SpeakScript>()
    private val log = mutableListOf<Call>()
    private val speakingState = MutableStateFlow(false)

    override val speaking: StateFlow<Boolean> = speakingState.asStateFlow()

    /** Все вызовы [speak] в порядке поступления. */
    val calls: List<Call> get() = synchronized(lock) { log.toList() }

    /** Сколько раз вызван [stop]. */
    @Volatile
    var stops: Int = 0
        private set

    fun enqueue(vararg scripts: SpeakScript): FakeVoiceOutput = apply { synchronized(lock) { queue.addAll(scripts) } }

    fun enqueue(vararg results: SpeakResult): FakeVoiceOutput = enqueue(*results.map { SpeakScript(it) }.toTypedArray())

    override fun readiness(language: Language): TtsReadiness = readinessFor(language)

    override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult {
        val script = synchronized(lock) {
            log += Call(text, language, route, now())
            queue.removeFirstOrNull() ?: default
        }
        if (script.result == SpeakResult.NotStarted) {
            delay(START_TIMEOUT_MS)
            return SpeakResult.NotStarted
        }
        if (script.speechMs > 0) {
            speakingState.value = true
            try {
                delay(script.speechMs)
            } finally {
                speakingState.value = false
            }
        }
        return script.result
    }

    override fun stop() {
        stops++
    }

    companion object {
        const val DEFAULT_SPEECH_MS = 1_500L

        /** Речь не началась за это время — NotStarted (10.13). */
        const val START_TIMEOUT_MS = 3_000L
    }
}
