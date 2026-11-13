package app.companion.sensors.privacy

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import app.companion.core.privacy.Pixelator

/**
 * Единственное место, где доступен необработанный кадр камеры (6.2).
 * `ImageProxy` закрывается сразу после копирования в `Bitmap`; кадр живёт только в памяти (6.6).
 * Сбой детектора или превышение 500 мс: кадр отброшен и освобождён, результат `null` (6.3).
 */
class FaceAnonymizer internal constructor(
    private val detector: MlKitFaceBoxDetector,
    pixelator: Pixelator,
    budgetMs: Long = FrameAnonymizationCore.FRAME_BUDGET_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {

    private val core = FrameAnonymizationCore(detector, pixelator, budgetMs)

    suspend fun anonymize(image: ImageProxy): AnonymizedFrame? {
        val capturedAt = clock()
        val bitmap = try {
            toUprightArgb(image)
        } catch (e: Exception) {
            null
        } finally {
            image.close()
        }
        val frame = core.anonymize(BitmapRawFrame(bitmap ?: return null)) ?: return null
        return AnonymizedFrame(frame.detach(), capturedAt)
    }

    override fun close() = detector.close()

    private fun toUprightArgb(image: ImageProxy): Bitmap {
        var bitmap = image.toBitmap()
        val rotation = image.imageInfo.rotationDegrees
        if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            bitmap = rotated
        }
        if (!bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888) {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            bitmap.recycle()
            bitmap = copy
        }
        return bitmap
    }

    companion object {
        fun create(): FaceAnonymizer = FaceAnonymizer(MlKitFaceBoxDetector(), Pixelator())
    }
}
