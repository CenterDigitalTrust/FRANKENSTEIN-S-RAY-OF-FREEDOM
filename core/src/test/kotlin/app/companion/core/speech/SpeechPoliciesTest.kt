package app.companion.core.speech

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class SpeechPoliciesTest : StringSpec({
    "retry: restart within 2 s, give up after 3 consecutive errors until reset" {
        val p = RecognizerRetryPolicy()
        val first = p.onError().shouldBeInstanceOf<RetryDecision.Restart>()
        (first.afterMs <= 2_000) shouldBe true
        p.onError().shouldBeInstanceOf<RetryDecision.Restart>()
        p.onError() shouldBe RetryDecision.GiveUp
        p.gaveUp shouldBe true
        p.onSuccess()
        p.onEnd(RecognizerEnd.NO_MATCH) shouldBe RetryDecision.GiveUp
        p.reset()
        p.onError().shouldBeInstanceOf<RetryDecision.Restart>()
    }

    "retry: success resets the counter; NO_MATCH and SPEECH_TIMEOUT are not errors" {
        val p = RecognizerRetryPolicy()
        p.onError(); p.onError()
        p.onSuccess()
        p.onError().shouldBeInstanceOf<RetryDecision.Restart>()
        p.onError().shouldBeInstanceOf<RetryDecision.Restart>()
        repeat(10) {
            p.onEnd(RecognizerEnd.NO_MATCH) shouldBe RetryDecision.Restart(0)
            p.onEnd(RecognizerEnd.SPEECH_TIMEOUT) shouldBe RetryDecision.Restart(0)
        }
        p.onError() shouldBe RetryDecision.GiveUp
    }

    "gate: interval extends 500 ms past end, overlaps merge" {
        val muted = RecognitionGate.mutedIntervals(listOf(3_000L..4_000L, 1_000L..2_000L, 2_300L..2_600L))
        muted shouldBe listOf(1_000L..4_500L)
        val apart = RecognitionGate.mutedIntervals(listOf(0L..100L, 1_000L..1_100L))
        apart shouldBe listOf(0L..600L, 1_000L..1_600L)
        RecognitionGate.isMuted(apart, 600) shouldBe true
        RecognitionGate.isMuted(apart, 601) shouldBe false
        RecognitionGate.isMuted(apart, 999) shouldBe false
        RecognitionGate.isMuted(listOf(0L..100L), 50) shouldBe true
        RecognitionGate.mutedIntervals(emptyList()) shouldBe emptyList()
    }

    "voice settings: clamp and snap to step, default rate 1.0" {
        VoiceSettings.volume(-5) shouldBe 0
        VoiceSettings.volume(44) shouldBe 40
        VoiceSettings.volume(45) shouldBe 50
        VoiceSettings.volume(250) shouldBe 100
        VoiceSettings.rate(0.1f) shouldBe 0.5f
        VoiceSettings.rate(1.04f) shouldBe 1.0f
        VoiceSettings.rate(1.26f) shouldBe 1.3f
        VoiceSettings.rate(9f) shouldBe 2.0f
        VoiceSettings.rate(Float.NaN) shouldBe VoiceSettings.DEFAULT_RATE
        VoiceSettings.DEFAULT_RATE shouldBe 1.0f
        VoiceSettings.isValidVolume(70) shouldBe true
        VoiceSettings.isValidVolume(75) shouldBe false
    }
})
