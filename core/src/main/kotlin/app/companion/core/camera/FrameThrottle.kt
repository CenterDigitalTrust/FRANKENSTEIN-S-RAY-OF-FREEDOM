package app.companion.core.camera

/**
 * Прореживает поток Кадров до целевой частоты (5.1): 2 к/с по умолчанию, 1 к/с в режиме экономии (5.6).
 *
 * Кадры пропускаются по сетке с шагом `1000 / targetFps` мс с допуском в четверть шага, поэтому дрожание
 * входного потока не теряет Кадры. Сетка сдвигается не меньше чем на шаг за Кадр, а после перерыва
 * следующий срок не раньше чем через половину шага от последнего Кадра, поэтому на любом интервале
 * 10 секунд средняя частота не превышает `targetFps` больше чем на 2 Кадра (при цели 1–2 к/с это не более 5 к/с).
 * Если входной поток не реже целевой частоты, средняя частота не ниже 1 к/с.
 *
 * Чистая логика без часов: время Кадра передаёт вызывающий код, моменты должны не убывать.
 */
class FrameThrottle(targetFps: Int = DEFAULT_FPS) {

    private var intervalMs: Long = intervalFor(targetFps)
    private var nextDueMs: Long? = null

    /** Текущая целевая частота, к/с, в диапазоне [MIN_FPS]..[MAX_FPS]. */
    var targetFps: Int = targetFps.coerceIn(MIN_FPS, MAX_FPS)
        private set

    /** Возвращает true, если Кадр с моментом [frameAtMs] нужно передать дальше. */
    fun accept(frameAtMs: Long): Boolean {
        val due = nextDueMs
        if (due != null && frameAtMs < due - intervalMs / 4) return false
        val gridNext = (due ?: frameAtMs) + intervalMs
        nextDueMs = maxOf(gridNext, frameAtMs + intervalMs / 2)
        return true
    }

    /** Меняет целевую частоту; следующий Кадр после смены пропускается сразу. */
    fun setTarget(fps: Int) {
        val clamped = fps.coerceIn(MIN_FPS, MAX_FPS)
        if (clamped == targetFps) return
        targetFps = clamped
        intervalMs = intervalFor(clamped)
        nextDueMs = null
    }

    companion object {
        const val DEFAULT_FPS = 2
        const val ECONOMY_FPS = 1
        const val MIN_FPS = 1
        const val MAX_FPS = 5

        private fun intervalFor(fps: Int): Long = 1000L / fps.coerceIn(MIN_FPS, MAX_FPS)
    }
}
