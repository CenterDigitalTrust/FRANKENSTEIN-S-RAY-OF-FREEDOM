package app.companion.core.escalation

import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.VoiceOutput
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Фразы поддержки на экране помощи красного Уровня (18.8): одна короткая фраза из `supportPhrases`
 * Выбранного_языка раз в [interval], не более [maxCount] раз, пока не вызван [stop]
 * (Кнопка_звонка или «Мне лучше»). Первая фраза — через [interval] после старта, после Статической_подсказки.
 */
class SupportPhraseScheduler(
    private val voice: VoiceOutput,
    private val phrases: () -> List<String>,
    private val language: () -> Language,
    private val interval: Duration = 60.seconds,
    private val maxCount: Int = 10,
) {
    private var job: Job? = null

    /** Сколько фраз произнесено с последнего [start]. */
    @Volatile
    var spokenCount: Int = 0
        private set

    val isRunning: Boolean get() = job?.isActive == true

    /** Запускает показ заново; предыдущий цикл останавливается. */
    fun start(scope: CoroutineScope) {
        stop()
        spokenCount = 0
        job = scope.launch {
            repeat(maxCount) { i ->
                delay(interval)
                val list = phrases().filter { it.isNotBlank() }
                if (list.isEmpty()) return@launch
                // Только Приватный_аудиовывод (8.3); показ текстом без звука — задача 10.13.
                voice.speak(list[i % list.size], language(), OutputRoute.PRIVATE_ONLY)
                spokenCount++
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
