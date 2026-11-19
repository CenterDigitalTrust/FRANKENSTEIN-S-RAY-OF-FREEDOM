package app.companion.sensors.labeling

import app.companion.core.model.SignId
import app.companion.core.signs.ImageLabelMapper
import app.companion.core.signs.SignDetectorConfig
import app.companion.sensors.privacy.AnonymizedFrame
import app.companion.sensors.privacy.testAnonymizedFrame
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File

private val configDir = File(System.getProperty("companion.configDir") ?: "../config")
private val config = SignDetectorConfig.parse(File(configDir, "sign-detectors.json").readText(Charsets.UTF_8))

/** Детектор-подделка: проверяет, что Кадр ещё открыт во время разметки. */
private class FakeLabelDetector(private val result: () -> List<Pair<String, Float>>) : LabelDetector {
    var openDuringLabeling: Boolean? = null
    var closed = false

    override suspend fun labels(frame: AnonymizedFrame): List<Pair<String, Float>> {
        openDuringLabeling = !frame.isClosed
        return result()
    }

    override fun close() { closed = true }
}

class ImageLabelSignSourceTest : FunSpec({

    test("метки переводятся в Признаки по config/sign-detectors.json") {
        val detector = FakeLabelDetector { listOf("Knife" to 0.9f, "Pub" to 0.75f, "Police" to 0.5f, "Tree" to 0.99f) }
        val source = ImageLabelSignSource(detector, ImageLabelMapper(config))

        val signs = runTest_ { source.detect(testAnonymizedFrame()) }

        signs.map { it.value } shouldContainExactly listOf("bar_nearby", "weapon_nearby")
    }

    test("Кадр закрывается сразу после разметки") {
        val detector = FakeLabelDetector { listOf("Bar" to 0.95f) }
        val source = ImageLabelSignSource(detector, ImageLabelMapper(config))
        val frame = testAnonymizedFrame()

        runTest_ { source.detect(frame) }

        detector.openDuringLabeling shouldBe true
        frame.isClosed shouldBe true
    }

    test("сбой разметки: пустой набор, Кадр закрыт") {
        val source = ImageLabelSignSource(FakeLabelDetector { error("labeler failed") }, ImageLabelMapper(config))
        val frame = testAnonymizedFrame()

        runTest_ { source.detect(frame) }.shouldBeEmpty()
        frame.isClosed shouldBe true
    }

    test("найденные Признаки попадают в поток signs") {
        val source = ImageLabelSignSource(FakeLabelDetector { listOf("Gun" to 0.85f) }, ImageLabelMapper(config))

        val emitted = runTest_ {
            val first = async { source.signs.first() }
            testScheduler.runCurrent()
            source.detect(testAnonymizedFrame())
            first.await()
        }

        emitted shouldBe setOf(SignId("weapon_nearby"))
    }

    test("close закрывает детектор") {
        val detector = FakeLabelDetector { emptyList() }
        ImageLabelSignSource(detector, ImageLabelMapper(config)).close()
        detector.closed shouldBe true
    }
})

private fun <T> runTest_(block: suspend kotlinx.coroutines.test.TestScope.() -> T): T {
    var result: Result<T>? = null
    runTest { result = runCatching { block() } }
    return result!!.getOrThrow()
}
