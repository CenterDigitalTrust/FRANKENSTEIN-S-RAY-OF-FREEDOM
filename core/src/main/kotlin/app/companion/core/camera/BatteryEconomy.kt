package app.companion.core.camera

/**
 * Режим экономии заряда с гистерезисом (5.6): включается при уровне ниже 15 % без зарядки,
 * выключается при уровне 20 % и выше или при зарядке, в промежутке 15–19 % состояние не меняется.
 *
 * Обычная частота Кадров хранится у вызывающего кода и не меняется, поэтому после выхода из экономии
 * [frameRate] возвращает частоту, действовавшую до снижения.
 */
class BatteryEconomy {

    /** true, пока действует режим экономии. */
    var active: Boolean = false
        private set

    /** Обновляет состояние по уровню заряда [levelPercent] (0–100) и признаку зарядки; возвращает [active]. */
    fun update(levelPercent: Int, charging: Boolean): Boolean {
        active = when {
            charging || levelPercent >= OFF_AT_PERCENT -> false
            levelPercent < ON_BELOW_PERCENT -> true
            else -> active
        }
        return active
    }

    /** Частота Кадров с учётом экономии: [FrameThrottle.ECONOMY_FPS] в экономии, иначе [normalFps]. */
    fun frameRate(normalFps: Int): Int = if (active) FrameThrottle.ECONOMY_FPS else normalFps

    companion object {
        const val ON_BELOW_PERCENT = 15
        const val OFF_AT_PERCENT = 20
    }
}
