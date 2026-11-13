package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.SpeechStatus
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class RecognitionGateTest : StringSpec({

    "recognition is cancelled while Voice_Output speaks and restarts 500 ms after it ends" {
        val factory = FakeRecognizerFactory()
        val main = FakeMainThread()
        val engine = OnDeviceSpeechEngine(factory::create, main)
        val gate = RecognitionGate(engine, main)
        engine.start(Language("uk"))

        gate.onSpeakingChanged(true)
        factory.last.cancels shouldBe 1
        engine.status.value shouldBe SpeechStatus.PAUSED

        main.advanceBy(2_000)
        gate.onSpeakingChanged(false)
        main.advanceBy(499)
        factory.totalStarts shouldBe 1
        engine.status.value shouldBe SpeechStatus.PAUSED
        main.advanceBy(1)
        factory.totalStarts shouldBe 2
        engine.status.value shouldBe SpeechStatus.ACTIVE
    }

    "speech starting again inside the tail keeps recognition off" {
        val main = FakeMainThread()
        val calls = mutableListOf<Boolean>()
        val gate = RecognitionGate({ calls += it }, main)

        gate.onSpeakingChanged(true)
        main.advanceBy(1_000)
        gate.onSpeakingChanged(false)
        main.advanceBy(300)
        gate.onSpeakingChanged(true)
        main.advanceBy(1_000)
        calls shouldBe listOf(true)
        gate.onSpeakingChanged(false)
        main.advanceBy(500)
        calls shouldBe listOf(true, false)
    }
})
