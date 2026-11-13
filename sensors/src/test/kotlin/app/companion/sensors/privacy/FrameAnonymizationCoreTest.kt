package app.companion.sensors.privacy

import app.companion.core.privacy.FaceBox
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest

private class FakeFrame(override val width: Int, override val height: Int) : RawFrame {
    var pixels = IntArray(width * height) { it }
    var releaseCount = 0

    override fun readArgb() = pixels.copyOf()
    override fun writeArgb(pixels: IntArray) { this.pixels = pixels.copyOf() }
    override fun release() { releaseCount++ }
}

class FrameAnonymizationCoreTest : FunSpec({

    test("лицо пикселизуется, кадр возвращается и не освобождается") {
        val frame = FakeFrame(64, 64)
        val original = frame.pixels.copyOf()
        val core = FrameAnonymizationCore<FakeFrame>({ listOf(FaceBox(8, 8, 40, 40)) })

        val result = runTest_ { core.anonymize(frame) }

        result shouldBe frame
        frame.releaseCount shouldBe 0
        frame.pixels.contentEquals(original) shouldBe false
    }

    test("без лиц пиксели не меняются") {
        val frame = FakeFrame(16, 16)
        val original = frame.pixels.copyOf()
        val core = FrameAnonymizationCore<FakeFrame>({ emptyList() })

        runTest_ { core.anonymize(frame) } shouldNotBe null
        frame.pixels.contentEquals(original) shouldBe true
    }

    test("сбой детектора: кадр отброшен и освобождён (6.3)") {
        val frame = FakeFrame(16, 16)
        val core = FrameAnonymizationCore<FakeFrame>({ error("detector failed") })

        runTest_ { core.anonymize(frame) }.shouldBeNull()
        frame.releaseCount shouldBe 1
    }

    test("детектор дольше 500 мс: кадр отброшен и освобождён (6.3)") {
        val frame = FakeFrame(16, 16)
        val core = FrameAnonymizationCore<FakeFrame>({ delay(501); emptyList() })

        runTest_ { core.anonymize(frame) }.shouldBeNull()
        frame.releaseCount shouldBe 1
    }

    test("детектор в пределах бюджета: кадр принят") {
        val frame = FakeFrame(16, 16)
        val core = FrameAnonymizationCore<FakeFrame>({ delay(499); emptyList() })

        runTest_ { core.anonymize(frame) } shouldBe frame
        frame.releaseCount shouldBe 0
    }
})

private fun <T> runTest_(block: suspend () -> T): T {
    var result: Result<T>? = null
    runTest { result = runCatching { block() } }
    return result!!.getOrThrow()
}
