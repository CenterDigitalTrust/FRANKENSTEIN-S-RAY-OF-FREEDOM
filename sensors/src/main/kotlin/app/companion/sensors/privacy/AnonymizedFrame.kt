package app.companion.sensors.privacy

import android.graphics.Bitmap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Кадр после пикселизации лиц (6.1, 6.2). Конструктор `internal`: создать его может только
 * [FaceAnonymizer], поэтому необработанный кадр нельзя передать в анализ изображения.
 * Хранит только пиксели, нужные для разметки изображения; живёт только в памяти (6.6).
 * [close] освобождает память; вызывается сразу после анализа (6.5).
 */
class AnonymizedFrame internal constructor(
    bitmap: Bitmap,
    /** Время захвата, мс (`System.currentTimeMillis`). */
    val capturedAt: Long,
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private var pixels: Bitmap? = bitmap

    val isClosed: Boolean get() = closed.get()

    /** Пиксели для разметки внутри `:sensors`. После [close] недоступны. */
    internal val bitmap: Bitmap
        get() = checkNotNull(pixels.takeUnless { closed.get() }) { "AnonymizedFrame is closed" }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            pixels?.recycle()
            pixels = null
        }
    }
}
