package app.companion.ui.audio

import app.companion.core.speech.AudioDeviceAnswers
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.core.speech.OutputKind
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** Ответы в памяти, как `DataStoreAudioDeviceAnswers`; при [fail] запись бросает исключение. */
private class MemoryAnswers : AudioDeviceAnswers {
    override val answers = MutableStateFlow<Map<DeviceKey, DeviceAnswer>>(emptyMap())
    val names = mutableMapOf<DeviceKey, String>()
    var fail = false

    override suspend fun set(key: DeviceKey, displayName: String, answer: DeviceAnswer) {
        if (fail) error("write failed")
        names[key] = displayName
        answers.update { it + (key to answer) }
    }

    override suspend fun forget(key: DeviceKey) {
        names -= key
        answers.update { it - key }
    }
}

private fun key(c: Char) = DeviceKey(c.toString().repeat(64))

private fun device(c: Char, name: String) = OutputDevice(OutputKind.BLUETOOTH_CLASSIC, key(c), name)

@OptIn(ExperimentalCoroutinesApi::class)
class AudioDeviceQuestionsTest : FunSpec({

    val buds = device('a', "Buds Pro")
    val speaker = device('b', "")

    test("a new device is asked once; a device with a saved answer is not asked (8.3)") {
        runTest(UnconfinedTestDispatcher()) {
            val answers = MemoryAnswers()
            answers.set(speaker.key, "", DeviceAnswer.NOT_PRIVATE)
            val questions = AudioDeviceQuestions(answers, backgroundScope)
            questions.ask(buds)
            questions.ask(buds)
            questions.ask(speaker)
            questions.pending.value shouldContainExactly listOf(buds)
        }
    }

    test("an answer in the dialog is saved with the display name and closes the notification") {
        runTest(UnconfinedTestDispatcher()) {
            val answers = MemoryAnswers()
            val closed = mutableListOf<DeviceKey>()
            val questions = AudioDeviceQuestions(answers, backgroundScope) { closed += it }
            questions.ask(buds)
            questions.answer(buds.key, DeviceAnswer.PRIVATE)
            answers.answers.value shouldBe mapOf(buds.key to DeviceAnswer.PRIVATE)
            answers.names[buds.key] shouldBe "Buds Pro"
            questions.pending.value.shouldBeEmpty()
            closed shouldContainExactly listOf(buds.key)
        }
    }

    test("an answer from the notification removes the dialog question") {
        runTest(UnconfinedTestDispatcher()) {
            val answers = MemoryAnswers()
            val closed = mutableListOf<DeviceKey>()
            val questions = AudioDeviceQuestions(answers, backgroundScope) { closed += it }
            questions.ask(buds)
            questions.ask(speaker)
            answers.set(buds.key, buds.displayName, DeviceAnswer.NOT_PRIVATE)
            questions.pending.value shouldContainExactly listOf(speaker)
            closed.shouldBeEmpty()
        }
    }

    test("closing without an answer saves nothing, so the device stays not private") {
        runTest(UnconfinedTestDispatcher()) {
            val answers = MemoryAnswers()
            val closed = mutableListOf<DeviceKey>()
            val questions = AudioDeviceQuestions(answers, backgroundScope) { closed += it }
            questions.ask(buds)
            questions.dismiss(buds.key)
            questions.dismiss(buds.key)
            answers.answers.value.shouldBeEmpty()
            questions.pending.value.shouldBeEmpty()
            closed shouldContainExactly listOf(buds.key)
        }
    }

    test("a failed save does not crash; the answer is not remembered") {
        runTest(UnconfinedTestDispatcher()) {
            val answers = MemoryAnswers().apply { fail = true }
            val questions = AudioDeviceQuestions(answers, backgroundScope)
            questions.ask(buds)
            questions.answer(buds.key, DeviceAnswer.PRIVATE)
            answers.answers.value.shouldBeEmpty()
            questions.pending.value.shouldBeEmpty()
            questions.ask(buds)
            questions.pending.value shouldContainExactly listOf(buds)
        }
    }
})
