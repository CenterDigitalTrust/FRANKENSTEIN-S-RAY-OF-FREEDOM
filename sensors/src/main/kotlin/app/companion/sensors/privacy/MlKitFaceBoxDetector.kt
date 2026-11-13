package app.companion.sensors.privacy

import android.graphics.Bitmap
import app.companion.core.privacy.FaceBox
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Кадр на основе изменяемого `Bitmap` ARGB_8888. */
internal class BitmapRawFrame(bitmap: Bitmap) : RawFrame {
    private var current: Bitmap? = bitmap

    val bitmap: Bitmap get() = checkNotNull(current) { "frame released" }
    override val width: Int = bitmap.width
    override val height: Int = bitmap.height

    override fun readArgb(): IntArray {
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return pixels
    }

    override fun writeArgb(pixels: IntArray) {
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    /** Отдаёт владение `Bitmap` вызывающему; после этого [release] ничего не делает. */
    fun detach(): Bitmap = bitmap.also { current = null }

    override fun release() {
        current?.recycle()
        current = null
    }
}

/**
 * ML Kit Face Detection на встроенной модели: быстрый режим, только рамки лиц,
 * без опорных точек, классификации, контуров и отслеживания (6.10).
 */
internal class MlKitFaceBoxDetector(
    private val client: FaceDetector = FaceDetection.getClient(OPTIONS),
) : FaceBoxDetector<BitmapRawFrame>, AutoCloseable {

    override suspend fun detect(frame: BitmapRawFrame): List<FaceBox> =
        suspendCancellableCoroutine { cont ->
            client.process(InputImage.fromBitmap(frame.bitmap, 0))
                .addOnSuccessListener(DIRECT) { faces ->
                    cont.resume(faces.map { face ->
                        val r = face.boundingBox
                        FaceBox(r.left, r.top, r.width().coerceAtLeast(0), r.height().coerceAtLeast(0))
                    })
                }
                .addOnFailureListener(DIRECT) { e -> cont.resumeWithException(e) }
        }

    override fun close() = client.close()

    companion object {
        private val DIRECT = Executor { it.run() }

        /** Минимальный размер лица (доля ширины кадра) с запасом относительно 32×32 пикселей (6.1). */
        const val MIN_FACE_SIZE = 0.04f

        val OPTIONS: FaceDetectorOptions = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(MIN_FACE_SIZE)
            .build()
    }
}
