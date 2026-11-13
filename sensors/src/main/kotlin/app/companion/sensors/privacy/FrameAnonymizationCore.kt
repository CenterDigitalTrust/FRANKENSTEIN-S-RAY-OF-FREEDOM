package app.companion.sensors.privacy

import app.companion.core.privacy.FaceBox
import app.companion.core.privacy.Pixelator
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/**
 * Необработанный кадр в памяти. Живёт только внутри `:sensors` и только до пикселизации:
 * его нельзя сохранить на диск, в кэш или в журнал (6.6).
 */
internal interface RawFrame {
    val width: Int
    val height: Int

    /** Копия пикселей ARGB построчно, размер `width * height`. */
    fun readArgb(): IntArray

    /** Записывает пиксели ARGB обратно в кадр. */
    fun writeArgb(pixels: IntArray)

    /** Освобождает память кадра; повторный вызов безопасен. */
    fun release()
}

/** Детектор лиц: возвращает только рамки, без признаков лица и без отслеживания (6.10). */
internal fun interface FaceBoxDetector<in F : RawFrame> {
    suspend fun detect(frame: F): List<FaceBox>
}

/**
 * Обнаружение лиц и пикселизация в пределах бюджета времени (6.1, 6.3).
 * При сбое детектора или превышении бюджета кадр освобождается сразу и возвращается `null`.
 */
internal class FrameAnonymizationCore<F : RawFrame>(
    private val detector: FaceBoxDetector<F>,
    private val pixelator: Pixelator = Pixelator(),
    private val budgetMs: Long = FRAME_BUDGET_MS,
) {
    init {
        require(budgetMs > 0) { "budgetMs must be > 0" }
    }

    /** Возвращает тот же кадр с пикселизированными лицами или `null`, если кадр отброшен и освобождён. */
    suspend fun anonymize(frame: F): F? {
        val done = try {
            withTimeoutOrNull(budgetMs) {
                val faces = detector.detect(frame)
                val pixels = frame.readArgb()
                pixelator.anonymize(pixels, frame.width, frame.height, faces)
                frame.writeArgb(pixels)
                pixels.fill(0)
                true
            } ?: false
        } catch (e: CancellationException) {
            frame.release()
            throw e
        } catch (e: Exception) {
            false
        }
        if (!done) {
            frame.release()
            return null
        }
        return frame
    }

    companion object {
        /** Бюджет на один кадр (6.3). */
        const val FRAME_BUDGET_MS = 500L
    }
}
