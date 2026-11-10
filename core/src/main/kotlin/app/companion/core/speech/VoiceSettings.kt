package app.companion.core.speech

import kotlin.math.roundToInt

/** Обрезка настроек голоса до допустимых диапазонов и шага (8.5). */
object VoiceSettings {
    const val MIN_VOLUME = 0
    const val MAX_VOLUME = 100
    const val VOLUME_STEP = 10
    const val DEFAULT_VOLUME = 100

    const val MIN_RATE = 0.5f
    const val MAX_RATE = 2.0f
    const val RATE_STEP = 0.1f
    const val DEFAULT_RATE = 1.0f

    /** Громкость в процентах: 0..100, кратна 10 (округление к ближайшему шагу). */
    fun volume(raw: Int): Int {
        val clamped = raw.coerceIn(MIN_VOLUME, MAX_VOLUME)
        return ((clamped + VOLUME_STEP / 2) / VOLUME_STEP) * VOLUME_STEP
    }

    /** Скорость речи: 0,5..2,0, кратна 0,1. NaN — скорость по умолчанию. */
    fun rate(raw: Float): Float {
        if (raw.isNaN()) return DEFAULT_RATE
        val tenths = (raw.coerceIn(MIN_RATE, MAX_RATE) * 10f).roundToInt().coerceIn(5, 20)
        return tenths / 10f
    }

    fun isValidVolume(v: Int): Boolean = v in MIN_VOLUME..MAX_VOLUME && v % VOLUME_STEP == 0

    fun isValidRate(r: Float): Boolean = !r.isNaN() && rate(r) == r
}
