package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.SpeakResult
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class AudioRouteMonitorTest : StringSpec({

    "headphones unplugged during a prompt stop it at once and it never moves to the speaker" {
        runTest {
            val main = FakeMainThread()
            val engine = FakeTtsEngine()
            val focus = FakeAudioFocus()
            val source = FakeAudioRouteSource().apply { headphones = true }
            val route = { if (source.headphones) PRIVATE_ROUTE else SPEAKER_ROUTE }
            val voice = TtsVoiceOutput(engine, focus, { VoiceParams(100, 1f) }, route, main)
            val monitor = AudioRouteMonitor(source, main) { voice.onPrivateRouteLost() }
            monitor.start()
            monitor.headphonesConnected.value shouldBe true
            engine.ready()

            val result = async { voice.speak("Похоже, стоит сделать паузу.", Language.UK, OutputRoute.PRIVATE_ONLY) }
            runCurrent()
            engine.started()
            source.headphones = false
            source.listener!!.onBecomingNoisy()
            runCurrent()

            result.await() shouldBe SpeakResult.RouteLost
            engine.stops shouldBe 1
            monitor.headphonesConnected.value shouldBe false
            focus.change(FocusChange.GAIN)
            engine.spoken shouldHaveSize 1
        }
    }

    "only a disconnect of connected headphones counts as a loss" {
        val main = FakeMainThread()
        val source = FakeAudioRouteSource()
        var losses = 0
        val monitor = AudioRouteMonitor(source, main) { losses++ }
        monitor.start()

        source.listener!!.onDevicesChanged()
        losses shouldBe 0
        source.headphones = true
        source.listener!!.onDevicesChanged()
        losses shouldBe 0
        monitor.headphonesConnected.value shouldBe true
        source.headphones = false
        source.listener!!.onDevicesChanged()
        losses shouldBe 1
        monitor.headphonesConnected.value shouldBe false
    }

    "call mode is tracked from audio mode changes" {
        val main = FakeMainThread()
        val source = FakeAudioRouteSource()
        val monitor = AudioRouteMonitor(source, main) {}
        monitor.start()
        monitor.inCall.value shouldBe false
        source.call = true
        source.listener!!.onModeChanged()
        monitor.inCall.value shouldBe true
        monitor.stop()
        source.listener shouldBe null
    }
})
