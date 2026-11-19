package app.companion.sensors.labeling

import app.companion.core.model.SignId
import app.companion.core.signs.ImageLabelMapper
import app.companion.core.signs.SignDetectorConfig
import app.companion.sensors.privacy.AnonymizedFrame
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Разметка изображения: пары (метка, уверенность). Принимает только [AnonymizedFrame] (6.2). */
internal interface LabelDetector : AutoCloseable {
    suspend fun labels(frame: AnonymizedFrame): List<Pair<String, Float>>
}

/**
 * Признаки по изображению: ML Kit Image Labeling на [AnonymizedFrame] → [ImageLabelMapper].
 * Кадр закрывается сразу после разметки (6.5). Ни Кадр, ни метки не сохраняются и не пишутся
 * в журнал; наружу уходят только идентификаторы Признаков (6.12, 10.1).
 */
class ImageLabelSignSource internal constructor(
    private val detector: LabelDetector,
    private val mapper: ImageLabelMapper,
) : AutoCloseable {

    private val _signs = MutableSharedFlow<Set<SignId>>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Непустые наборы Признаков, найденных в Кадрах. */
    val signs: SharedFlow<Set<SignId>> = _signs.asSharedFlow()

    /** Размечает [frame], закрывает его и возвращает найденные Признаки. Сбой разметки: пустой набор. */
    suspend fun detect(frame: AnonymizedFrame): Set<SignId> {
        val labels = try {
            detector.labels(frame)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Подробности ошибки не пишутся: в них могут быть сведения о Кадре (6.12).
            emptyList()
        } finally {
            frame.close()
        }
        val found = mapper.map(labels)
        if (found.isNotEmpty()) _signs.tryEmit(found)
        return found
    }

    override fun close() = detector.close()

    companion object {
        /** Встроенная модель (bundled): работает без сети (6.7, 6.10). */
        fun create(config: SignDetectorConfig): ImageLabelSignSource {
            val threshold = config.imageLabelSigns.minOfOrNull { it.minConfidence } ?: DEFAULT_THRESHOLD
            val options = ImageLabelerOptions.Builder().setConfidenceThreshold(threshold).build()
            return ImageLabelSignSource(MlKitLabelDetector(ImageLabeling.getClient(options)), ImageLabelMapper(config))
        }

        private const val DEFAULT_THRESHOLD = 0.5f
    }
}

/**
 * ML Kit Image Labeling. Ожидание не прерывается отменой: Кадр нельзя освободить,
 * пока ML Kit читает его пиксели.
 */
internal class MlKitLabelDetector(private val client: ImageLabeler) : LabelDetector {

    override suspend fun labels(frame: AnonymizedFrame): List<Pair<String, Float>> =
        suspendCoroutine { cont ->
            client.process(InputImage.fromBitmap(frame.bitmap, 0))
                .addOnSuccessListener(DIRECT) { labels -> cont.resume(labels.map { it.text to it.confidence }) }
                .addOnFailureListener(DIRECT) { e -> cont.resumeWithException(e) }
        }

    override fun close() = client.close()

    private companion object {
        val DIRECT = Executor { it.run() }
    }
}
