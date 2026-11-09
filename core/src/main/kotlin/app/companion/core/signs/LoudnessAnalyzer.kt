package app.companion.core.signs

import app.companion.core.model.SignId
import app.companion.core.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Превращает поток значений `RecognitionListener.onRmsChanged(rmsdB)` в Признак громкости
 * (конфликт 1 дизайна: отдельного AudioRecord нет). Признак выдаётся, когда уровень не ниже
 * порога держится [LoudnessConfig.minDurationMs]; пока громко, он повторяется каждые minDurationMs,
 * чтобы оставаться в [SignWindow]. Падение ниже порога сбрасывает отсчёт.
 */
class LoudnessAnalyzer(private val config: LoudnessConfig, private val clock: Clock) {
    private var loudSince: Instant? = null

    fun onRms(rmsDb: Float): SignId? {
        if (rmsDb.isNaN() || rmsDb < config.thresholdDb) {
            loudSince = null
            return null
        }
        val now = clock.now()
        val since = loudSince ?: now.also { loudSince = it }
        if (Duration.between(since, now).toMillis() < config.minDurationMs) return null
        loudSince = now
        return config.sign
    }

    /** Сброс при паузе, остановке или перезапуске распознавателя. */
    fun reset() {
        loudSince = null
    }
}
