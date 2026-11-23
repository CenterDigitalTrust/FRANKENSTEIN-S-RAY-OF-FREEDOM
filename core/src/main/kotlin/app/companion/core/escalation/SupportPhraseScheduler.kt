package app.companion.core.escalation

import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.RouteState
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.VoiceOutput
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Как дошла одна фраза поддержки (18.8, 18.14). */
sealed interface SupportPhraseOutcome {
    /** Произнесена в Приватный_аудиовывод. */
    data object Spoken : SupportPhraseOutcome

    /** Показана текстом на экране помощи без звука: маршрут не приватный, пропал посреди фразы или речь не удалась. */
    data object ShownAsText : SupportPhraseOutcome
}

/**
 * Фразы поддержки на экране помощи красного Уровня (18.8, 18.14, Д10): одна короткая фраза из `supportPhrases`
 * Выбранного_языка раз в [interval], не более [maxCount] раз, пока не вызван [stop]
 * (Кнопка_звонка или «Мне лучше»). Первая фраза — через [interval] после старта, после Статической_подсказки.
 *
 * Фраза звучит только через `voice.speak(…, PRIVATE_ONLY)` при [RouteState.Private]. Иначе она показывается
 * текстом через [HelpUi.showSupportPhrase]. Если маршрут пропал посреди фразы ([SpeakResult.RouteLost]) или речь
 * не удалась, та же фраза сразу показывается текстом и повторно не произносится. В `SilentPromptNotifier`
 * фразы не уходят, чтобы не было повторных звуковых сигналов. Показ текстом считается так же, как произнесение.
 */
class SupportPhraseScheduler(
    private val voice: VoiceOutput,
    private val ui: HelpUi,
    private val route: () -> RouteState,
    private val phrases: () -> List<String>,
    private val language: () -> Language,
    private val interval: Duration = 60.seconds,
    private val maxCount: Int = 10,
) {
    private var job: Job? = null
    private val log = mutableListOf<SupportPhraseOutcome>()

    /** Сколько фраз выдано с последнего [start]: произнесённых и показанных текстом. */
    @Volatile
    var deliveredCount: Int = 0
        private set

    /** Итоги выданных фраз с последнего [start] в порядке выдачи. */
    val outcomes: List<SupportPhraseOutcome> get() = synchronized(log) { log.toList() }

    val isRunning: Boolean get() = job?.isActive == true

    /** Запускает показ заново; предыдущий цикл останавливается. */
    fun start(scope: CoroutineScope) {
        stop()
        deliveredCount = 0
        synchronized(log) { log.clear() }
        job = scope.launch {
            repeat(maxCount) { i ->
                delay(interval)
                val list = phrases().filter { it.isNotBlank() }
                if (list.isEmpty()) return@launch
                val outcome = deliver(list[i % list.size], language())
                synchronized(log) { log += outcome }
                deliveredCount++
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun deliver(text: String, lang: Language): SupportPhraseOutcome {
        if (route() !is RouteState.Private) return showText(text)
        val result = try {
            voice.speak(text, lang, OutputRoute.PRIVATE_ONLY)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SpeakResult.Failed
        }
        // RouteLost, Failed, NotStarted: фраза не прозвучала целиком — сразу текстом, без повторной речи.
        return if (result == SpeakResult.Completed) SupportPhraseOutcome.Spoken else showText(text)
    }

    private fun showText(text: String): SupportPhraseOutcome {
        ui.showSupportPhrase(text)
        return SupportPhraseOutcome.ShownAsText
    }
}
