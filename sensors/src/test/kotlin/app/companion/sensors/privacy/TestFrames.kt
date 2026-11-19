package app.companion.sensors.privacy

import android.graphics.Bitmap

/**
 * [AnonymizedFrame] для JVM-тестов. У заглушки `Bitmap` нет открытого конструктора, поэтому
 * экземпляр создаётся без него; методы заглушки возвращают значения по умолчанию
 * (`unitTests.isReturnDefaultValues`).
 */
internal fun testAnonymizedFrame(capturedAt: Long = 0L): AnonymizedFrame =
    AnonymizedFrame(stubBitmap(), capturedAt)

private fun stubBitmap(): Bitmap {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val field = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = field.get(null)
    return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, Bitmap::class.java) as Bitmap
}
