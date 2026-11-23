package app.companion.core.speech

import app.companion.core.FakeClock
import app.companion.core.FakeSilentPromptNotifier
import app.companion.core.FakeVoiceOutput
import app.companion.core.SpeakScript
import app.companion.core.gen.AUDIO_DEVICE_POOL
import app.companion.core.gen.deliveryOutcomes
import app.companion.core.model.Language
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.next
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val TEXT = "Схоже, зараз непросто. Зроби паузу й подзвони куратору."

private val HEADPHONES = AUDIO_DEVICE_POOL.first { it.kind == OutputKind.WIRED_HEADPHONES }
private val SPEAKER = AUDIO_DEVICE_POOL.first { it.kind == OutputKind.BUILTIN_SPEAKER }
private val BT_UNKNOWN = AUDIO_DEVICE_POOL.first { it.kind == OutputKind.BLUETOOTH_CLASSIC }
private val PRIVATE = RouteState.Private(listOf(HEADPHONES))
private val NOT_PRIVATE = RouteState.NotPrivate(emptyList())

@OptIn(ExperimentalCoroutinesApi::class)
private class Harness(
    val test: TestScope,
    var route: RouteState = PRIVATE,
    var volume: Int = 100,
    var readiness: TtsReadiness = TtsReadiness.READY,
) {
    val clock = FakeClock()
    val asked = mutableListOf<Language>()
    val voice = FakeVoiceOutput(readinessFor = { asked += it; readiness }, now = { test.currentTime })
    val silent = FakeSilentPromptNotifier(now = { test.currentTime })
    val output = PrivatePromptOutput(voice, { route }, { volume }, silent, clock)

    suspend fun deliver(text: String = TEXT, language: Language = Language.UK) = output.deliver(text, language)
}

class DeliveryPolicyTest : StringSpec({

    "speaks only with a private route, volume above zero and a ready engine (8.1)" {
        DeliveryPolicy.decide(PRIVATE, 100, TtsReadiness.READY) shouldBe DeliveryDecision.Speak
        DeliveryPolicy.decide(PRIVATE, 1, TtsReadiness.READY) shouldBe DeliveryDecision.Speak
    }

    "route that is not private: silent NO_PRIVATE_ROUTE, also with devices waiting for an answer (8.3, 8.9)" {
        for (route in listOf(NOT_PRIVATE, RouteState.NotPrivate(listOf(BT_UNKNOWN)))) {
            DeliveryPolicy.decide(route, 100, TtsReadiness.READY) shouldBe DeliveryDecision.Silent(SilentReason.NO_PRIVATE_ROUTE)
        }
        val mixed = AudioOutputClassifier.route(listOf(HEADPHONES, SPEAKER), emptyMap())
        DeliveryPolicy.decide(mixed, 100, TtsReadiness.READY) shouldBe DeliveryDecision.Silent(SilentReason.NO_PRIVATE_ROUTE)
    }

    "volume 0 %: silent VOLUME_ZERO (8.9)" {
        DeliveryPolicy.decide(PRIVATE, 0, TtsReadiness.READY) shouldBe DeliveryDecision.Silent(SilentReason.VOLUME_ZERO)
    }

    "engine still initializing: silent TTS_NOT_READY (8.9)" {
        DeliveryPolicy.decide(PRIVATE, 100, TtsReadiness.INITIALIZING) shouldBe DeliveryDecision.Silent(SilentReason.TTS_NOT_READY)
    }

    "engine unavailable for the language: silent TTS_UNAVAILABLE (8.7)" {
        DeliveryPolicy.decide(PRIVATE, 100, TtsReadiness.UNAVAILABLE) shouldBe DeliveryDecision.Silent(SilentReason.TTS_UNAVAILABLE)
    }

    "reason order: route, then volume, then readiness" {
        DeliveryPolicy.decide(NOT_PRIVATE, 0, TtsReadiness.UNAVAILABLE) shouldBe DeliveryDecision.Silent(SilentReason.NO_PRIVATE_ROUTE)
        DeliveryPolicy.decide(PRIVATE, 0, TtsReadiness.INITIALIZING) shouldBe DeliveryDecision.Silent(SilentReason.VOLUME_ZERO)
    }

    "mode: SPOKEN, SILENT_NOTIFICATION or null" {
        val clock = FakeClock()
        DeliveryResult.Spoken(clock.timestamp()).mode shouldBe DeliveryMode.SPOKEN
        DeliveryResult.SilentNotification(clock.timestamp(), SilentReason.ROUTE_LOST).mode shouldBe DeliveryMode.SILENT_NOTIFICATION
        DeliveryResult.NotDelivered.mode shouldBe null
    }
})

@OptIn(ExperimentalCoroutinesApi::class)
class PrivatePromptOutputTest : StringSpec({

    "silent decision: notification at once with the full text, no speech, recognition not paused (8.7, 8.9, 8.12)" {
        data class Case(val route: RouteState, val volume: Int, val readiness: TtsReadiness, val reason: SilentReason)
        val cases = listOf(
            Case(NOT_PRIVATE, 100, TtsReadiness.READY, SilentReason.NO_PRIVATE_ROUTE),
            Case(PRIVATE, 0, TtsReadiness.READY, SilentReason.VOLUME_ZERO),
            Case(PRIVATE, 100, TtsReadiness.INITIALIZING, SilentReason.TTS_NOT_READY),
            Case(PRIVATE, 100, TtsReadiness.UNAVAILABLE, SilentReason.TTS_UNAVAILABLE),
        )
        for (c in cases) runTest {
            val h = Harness(this, c.route, c.volume, c.readiness)
            val result = h.deliver()
            result shouldBe DeliveryResult.SilentNotification(h.clock.timestamp(), c.reason)
            h.silent.shown shouldContainExactly listOf(FakeSilentPromptNotifier.Shown(TEXT, Language.UK, 0L))
            h.voice.calls.shouldBeEmpty()
            h.voice.speaking.value shouldBe false
            currentTime shouldBe 0L
        }
    }

    "readiness is asked for the prompt language" {
        runTest {
            val h = Harness(this)
            h.deliver(language = Language.EN)
            h.asked shouldContainExactly listOf(Language.EN)
            h.voice.calls.single().language shouldBe Language.EN
        }
    }

    "Completed: Spoken after the speech, one PRIVATE_ONLY call, speaking only while the sound plays (8.1, 8.2, 8.3)" {
        runTest {
            val h = Harness(this)
            h.voice.enqueue(SpeakScript(SpeakResult.Completed, speechMs = 1_200))
            val result = async { h.deliver() }
            runCurrent()
            h.voice.speaking.value shouldBe true
            advanceTimeBy(1_201)
            result.await() shouldBe DeliveryResult.Spoken(h.clock.timestamp())
            h.voice.speaking.value shouldBe false
            h.voice.calls.map { it.route } shouldContainExactly listOf(OutputRoute.PRIVATE_ONLY)
            h.voice.calls.single().text shouldBe TEXT
            h.silent.shown.shouldBeEmpty()
        }
    }

    "RouteLost: one silent notification with the full text right after the stop, no repeated speech (8.4)" {
        runTest {
            val h = Harness(this)
            h.voice.enqueue(SpeakScript(SpeakResult.RouteLost, speechMs = 700))
            val result = h.deliver()
            result shouldBe DeliveryResult.SilentNotification(h.clock.timestamp(), SilentReason.ROUTE_LOST)
            h.silent.shown shouldContainExactly listOf(FakeSilentPromptNotifier.Shown(TEXT, Language.UK, 700L))
            h.voice.calls.size shouldBe 1
            h.voice.speaking.value shouldBe false
        }
    }

    "Failed before or during speech: one silent notification TTS_ERROR, no repeated speech (8.8)" {
        for (speechMs in listOf(0L, 900L)) runTest {
            val h = Harness(this)
            h.voice.enqueue(SpeakScript(SpeakResult.Failed, speechMs))
            h.deliver() shouldBe DeliveryResult.SilentNotification(h.clock.timestamp(), SilentReason.TTS_ERROR)
            h.silent.shown shouldContainExactly listOf(FakeSilentPromptNotifier.Shown(TEXT, Language.UK, speechMs))
            h.voice.calls.size shouldBe 1
        }
    }

    "exception from speech synthesis counts as Failed" {
        runTest {
            val h = Harness(this)
            val output = PrivatePromptOutput(
                object : VoiceOutput by h.voice {
                    override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult =
                        throw IllegalStateException("engine died")
                },
                { PRIVATE }, { 100 }, h.silent, h.clock,
            )
            output.deliver(TEXT, Language.RU) shouldBe DeliveryResult.SilentNotification(h.clock.timestamp(), SilentReason.TTS_ERROR)
            h.silent.shown.single().text shouldBe TEXT
        }
    }

    "NotStarted: NotDelivered without a notification (10.13)" {
        runTest {
            val h = Harness(this)
            h.voice.enqueue(SpeakResult.NotStarted)
            h.deliver() shouldBe DeliveryResult.NotDelivered
            h.silent.shown.shouldBeEmpty()
            h.voice.calls.size shouldBe 1
            h.voice.speaking.value shouldBe false
        }
    }

    "notification refused: NotDelivered on the silent path and after RouteLost or Failed" {
        runTest {
            val h = Harness(this, route = NOT_PRIVATE)
            h.silent.accept = false
            h.deliver() shouldBe DeliveryResult.NotDelivered
            h.route = PRIVATE
            h.voice.enqueue(SpeakResult.RouteLost, SpeakResult.Failed)
            h.deliver() shouldBe DeliveryResult.NotDelivered
            h.deliver() shouldBe DeliveryResult.NotDelivered
            h.silent.shown.size shouldBe 3
            h.voice.calls.size shouldBe 2
        }
    }

    "notification not published within 2 s: NotDelivered at 2 s" {
        runTest {
            val h = Harness(this, route = NOT_PRIVATE)
            h.silent.delayMs = 5_000
            h.deliver() shouldBe DeliveryResult.NotDelivered
            currentTime shouldBe PrivatePromptOutput.SHOW_TIMEOUT.inWholeMilliseconds
        }
    }

    "deliveryOutcomes covers every route kind, readiness, speech result and refusal" {
        val outcomes = List(1_000) { Arb.deliveryOutcomes().next() }
        outcomes.map { it.route::class }.toSet() shouldBe setOf(RouteState.Private::class, RouteState.NotPrivate::class)
        outcomes.map { it.readiness }.toSet() shouldBe TtsReadiness.entries.toSet()
        outcomes.map { it.speak.result }.toSet() shouldBe
            setOf(SpeakResult.Completed, SpeakResult.RouteLost, SpeakResult.Failed, SpeakResult.NotStarted)
        outcomes.any { it.volumePercent == 0 } shouldBe true
        outcomes.any { !it.notificationAccepted } shouldBe true
        outcomes.any { it.speak.result == SpeakResult.Failed && it.speak.speechMs == 0L } shouldBe true
        outcomes.all { it.volumePercent in 0..100 } shouldBe true
    }
})
