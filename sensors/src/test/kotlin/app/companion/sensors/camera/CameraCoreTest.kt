package app.companion.sensors.camera

import app.companion.core.camera.FrameThrottle
import app.companion.sensors.privacy.AnonymizedFrame
import app.companion.sensors.privacy.testAnonymizedFrame
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope

internal class FakeFrame(val at: Long) {
    var releases = 0
}

internal class FakeBinder : CameraBinder<FakeFrame> {
    /** true: камера свободна; false: занята; null: открытие зависает. */
    var available: Boolean? = true
    var binds = 0
    var sink: ((FakeFrame) -> Unit)? = null
    var lost: (() -> Unit)? = null

    override suspend fun bind(sink: (FakeFrame) -> Unit, onLost: () -> Unit) {
        binds++
        when (available) {
            true -> { this.sink = sink; lost = onLost }
            false -> error("camera in use")
            null -> awaitCancellation()
        }
    }

    override fun unbind() { sink = null; lost = null }
}

/** CameraCore на виртуальном времени с подделками камеры и анонимизатора. */
internal class FakeCameraRig(val scope: TestScope = TestScope()) {
    val binder = FakeBinder()
    val frames = mutableListOf<FakeFrame>()
    val anonymized = mutableListOf<FakeFrame>()
    val consumed = mutableListOf<AnonymizedFrame>()
    var openInConsumer = true

    val core = CameraCore(
        binder = binder,
        anonymize = { f -> anonymized += f; f.releases++; testAnonymizedFrame(f.at) },
        release = { it.releases++ },
        consumer = { frame -> openInConsumer = openInConsumer && !frame.isClosed; consumed += frame },
        scope = scope,
        clock = { scope.testScheduler.currentTime },
    )

    fun advance(ms: Long) {
        scope.testScheduler.advanceTimeBy(ms)
        scope.testScheduler.runCurrent()
    }

    /** Подаёт Кадр каждые [stepMs] в течение [durationMs]. */
    fun feed(durationMs: Long, stepMs: Long = 100) {
        var t = 0L
        while (t < durationMs) {
            val frame = FakeFrame(scope.testScheduler.currentTime)
            frames += frame
            (binder.sink ?: error("camera not bound")).invoke(frame)
            advance(stepMs)
            t += stepMs
        }
    }
}

class CameraCoreTest : FunSpec({

    test("занятая камера: «камера недоступна» сразу, повтор через 60 с и восстановление (5.4)") {
        val rig = FakeCameraRig()
        rig.binder.available = false
        rig.core.start()
        rig.advance(0)
        rig.core.status.value shouldBe CameraStatus.UNAVAILABLE
        rig.binder.binds shouldBe 1

        rig.advance(59_999)
        rig.binder.binds shouldBe 1
        rig.advance(1)
        rig.binder.binds shouldBe 2
        rig.core.status.value shouldBe CameraStatus.UNAVAILABLE

        rig.binder.available = true
        rig.advance(60_000)
        rig.binder.binds shouldBe 3
        rig.core.status.value shouldBe CameraStatus.ACTIVE

        rig.advance(120_000)
        rig.binder.binds shouldBe 3
    }

    test("зависшее открытие камеры: «камера недоступна» не позже 2 с") {
        val rig = FakeCameraRig()
        rig.binder.available = null
        rig.core.start()
        rig.advance(2_000)
        rig.core.status.value shouldBe CameraStatus.UNAVAILABLE
    }

    test("камера потеряна во время сессии: статус сразу, повтор через 60 с") {
        val rig = FakeCameraRig()
        rig.core.start()
        rig.advance(0)
        rig.core.status.value shouldBe CameraStatus.ACTIVE

        rig.binder.lost!!.invoke()
        rig.core.status.value shouldBe CameraStatus.UNAVAILABLE
        rig.advance(59_999)
        rig.binder.binds shouldBe 1
        rig.advance(1)
        rig.binder.binds shouldBe 2
        rig.core.status.value shouldBe CameraStatus.ACTIVE
    }

    test("stop (Пауза или конец сессии) прекращает повторы") {
        val rig = FakeCameraRig()
        rig.binder.available = false
        rig.core.start()
        rig.advance(0)
        rig.core.stop()
        rig.core.status.value shouldBe CameraStatus.OFF

        rig.binder.available = true
        rig.advance(180_000)
        rig.binder.binds shouldBe 1
        rig.core.status.value shouldBe CameraStatus.OFF
    }

    test("прореживание: 2 к/с, а после перехода в экономию 1 к/с (5.1, 5.6)") {
        val rig = FakeCameraRig()
        rig.core.start()
        rig.advance(0)

        rig.feed(10_000)
        rig.anonymized.size shouldBeInRange 19..22

        rig.core.setFrameRate(FrameThrottle.ECONOMY_FPS)
        val before = rig.anonymized.size
        rig.feed(10_000)
        (rig.anonymized.size - before) shouldBeInRange 9..12
    }

    test("каждый Кадр закрыт ровно один раз; AnonymizedFrame закрыт после потребителя (6.2)") {
        val rig = FakeCameraRig()
        rig.core.start()
        rig.advance(0)
        rig.feed(3_000)

        rig.frames.forEach { it.releases shouldBe 1 }
        rig.consumed.size shouldBe rig.anonymized.size
        rig.openInConsumer shouldBe true
        rig.consumed.forEach { it.isClosed shouldBe true }
    }

    test("после stop Кадры только освобождаются, анонимизатор их не получает") {
        val rig = FakeCameraRig()
        rig.core.start()
        rig.advance(0)
        val sink = rig.binder.sink!!
        rig.core.stop()

        val frame = FakeFrame(0)
        sink(frame)
        rig.advance(0)
        frame.releases shouldBe 1
        rig.anonymized.size shouldBe 0
    }
})
