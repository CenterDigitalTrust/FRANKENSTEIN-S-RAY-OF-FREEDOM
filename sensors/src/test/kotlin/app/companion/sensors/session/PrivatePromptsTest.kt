package app.companion.sensors.session

import app.companion.core.model.Language
import app.companion.core.speech.DeliveryResult
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.RouteState
import app.companion.core.speech.SilentPromptNotifier
import app.companion.core.speech.SilentReason
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import app.companion.core.speech.VoiceOutput
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest

private class RecordingVoice : VoiceOutput {
    var result: SpeakResult = SpeakResult.Completed
    var ready = TtsReadiness.READY
    val spoken = mutableListOf<Pair<String, OutputRoute>>()
    override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult {
        spoken += text to route
        return result
    }
    override fun stop() = Unit
    override fun readiness(language: Language) = ready
    override val speaking: StateFlow<Boolean> = MutableStateFlow(false)
}

private class RecordingSilent : SilentPromptNotifier {
    val shown = mutableListOf<String>()
    override suspend fun show(text: String, language: Language): Boolean {
        shown += text
        return true
    }
}

/** Порты приватного вывода с подделками голоса и уведомлений; операции пишутся в [log]. */
private class FakePorts : PrivatePromptPorts {
    val log = mutableListOf<String>()
    val voice = RecordingVoice()
    val silent = RecordingSilent()
    var route: RouteState = RouteState.Private(emptyList())
    var volume = 100
    var failRouteStop = false
    override val voiceOutput: VoiceOutput get() = voice
    override val silentPrompts: SilentPromptNotifier get() = silent
    override fun promptRoute(): RouteState = route
    override fun voiceVolumePercent(): Int = volume
    override fun startAudioRoute() { log += "route.start" }
    override fun stopAudioRoute() {
        log += "route.stop"
        if (failRouteStop) error("route stop failed")
    }
    override fun holdLockWatch() { log += "lock.hold" }
    override fun releaseLockWatch() { log += "lock.release" }
}

private const val TEXT = "Looks like a tense moment. Maybe step aside and call your sponsor."

class PrivatePromptsTest : FunSpec({

    test("prompt without a private route goes to the silent notification, not to speech") {
        runTest {
            val ports = FakePorts().apply { route = RouteState.NotPrivate(emptyList()) }
            val result = ports.promptOutput(VirtualClock(this)).deliver(TEXT, Language.EN)

            ports.voice.spoken.shouldBeEmpty()
            ports.silent.shown shouldContainExactly listOf(TEXT)
            result.shouldBeInstanceOf<DeliveryResult.SilentNotification>().reason shouldBe SilentReason.NO_PRIVATE_ROUTE
        }
    }

    test("prompt on the private route is spoken only as PRIVATE_ONLY") {
        runTest {
            val ports = FakePorts()
            val result = ports.promptOutput(VirtualClock(this)).deliver(TEXT, Language.EN)

            ports.voice.spoken shouldContainExactly listOf(TEXT to OutputRoute.PRIVATE_ONLY)
            ports.silent.shown.shouldBeEmpty()
            result.shouldBeInstanceOf<DeliveryResult.Spoken>()
        }
    }

    test("zero volume shows the silent notification without speech") {
        runTest {
            val ports = FakePorts().apply { volume = 0 }
            val result = ports.promptOutput(VirtualClock(this)).deliver(TEXT, Language.EN)

            ports.voice.spoken.shouldBeEmpty()
            result.shouldBeInstanceOf<DeliveryResult.SilentNotification>().reason shouldBe SilentReason.VOLUME_ZERO
        }
    }

    test("route lost during speech shows the full text once, without repeating speech") {
        runTest {
            val ports = FakePorts().apply { voice.result = SpeakResult.RouteLost }
            val result = ports.promptOutput(VirtualClock(this)).deliver(TEXT, Language.EN)

            ports.voice.spoken.size shouldBe 1
            ports.silent.shown shouldContainExactly listOf(TEXT)
            result.shouldBeInstanceOf<DeliveryResult.SilentNotification>().reason shouldBe SilentReason.ROUTE_LOST
        }
    }

    test("route is read before each prompt") {
        runTest {
            val ports = FakePorts()
            val output = ports.promptOutput(VirtualClock(this))
            output.deliver(TEXT, Language.EN)
            ports.route = RouteState.NotPrivate(emptyList())
            output.deliver(TEXT, Language.EN)

            ports.voice.spoken.size shouldBe 1
            ports.silent.shown shouldContainExactly listOf(TEXT)
        }
    }

    test("session output starts and stops the audio route and the lock watch") {
        val ports = FakePorts()
        val session = ports.sessionOutput()
        session.start()
        session.stop()

        ports.log shouldContainExactly listOf("route.start", "lock.hold", "route.stop", "lock.release")
    }

    test("lock watch is released even when the audio route fails to stop") {
        val ports = FakePorts().apply { failRouteStop = true }
        val session = ports.sessionOutput()
        session.start()
        shouldThrow<IllegalStateException> { session.stop() }

        ports.log shouldContainExactly listOf("route.start", "lock.hold", "route.stop", "lock.release")
    }
})
