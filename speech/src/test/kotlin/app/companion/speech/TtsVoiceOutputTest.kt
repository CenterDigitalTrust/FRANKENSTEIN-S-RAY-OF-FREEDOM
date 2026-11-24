package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.RouteState
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val PROMPT = "Похоже, сейчас непросто. Можно сделать паузу и позвонить куратору."

@OptIn(ExperimentalCoroutinesApi::class)
private class Harness(val scope: TestScope, var params: VoiceParams = VoiceParams(100, 1.0f)) {
    val main = FakeMainThread()
    val engine = FakeTtsEngine()
    val focus = FakeAudioFocus()
    var route: RouteState = PRIVATE_ROUTE
    val muted = mutableListOf<Boolean>()
    val gate = RecognitionGate({ muted += it }, main)

    // Конструктор не принимает уведомителя: TtsVoiceOutput не может показать уведомление или вибрацию.
    val voice = TtsVoiceOutput(engine, focus, { params }, { route }, main, gate)

    fun speak(
        text: String = PROMPT,
        language: Language = Language.UK,
        output: OutputRoute = OutputRoute.PRIVATE_ONLY,
    ): Deferred<SpeakResult> = scope.async { voice.speak(text, language, output) }.also { scope.runCurrent() }

    fun advance(ms: Long) {
        main.advanceBy(ms)
        scope.runCurrent()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TtsVoiceOutputTest : StringSpec({

    "speaks at once in the selected language with settings and mutes recognition while speaking" {
        runTest {
            val h = Harness(this, VoiceParams(volumePercent = 72, rate = 1.34f))
            h.engine.ready()
            val result = h.speak()

            h.engine.spoken shouldHaveSize 1
            h.engine.spoken[0].text shouldBe PROMPT
            h.engine.spoken[0].tag shouldBe "uk-UA"
            h.engine.spoken[0].volume shouldBe 0.7f
            h.engine.spoken[0].rate shouldBe 1.3f
            h.engine.started()
            h.voice.speaking.value shouldBe true
            h.muted shouldBe listOf(true)

            h.engine.done()
            runCurrent()
            result.await() shouldBe SpeakResult.Completed
            h.voice.speaking.value shouldBe false
            h.focus.abandons shouldBe 1
            h.advance(500)
            h.muted shouldBe listOf(true, false)

            h.params = VoiceParams(30, 0.5f)
            val next = h.speak(language = Language.EN)
            h.engine.spoken.last().volume shouldBe 0.3f
            h.engine.spoken.last().rate shouldBe 0.5f
            h.engine.spoken.last().tag shouldBe "en-US"
            h.engine.started()
            h.engine.done()
            runCurrent()
            next.await() shouldBe SpeakResult.Completed
        }
    }

    "missing voice: UNAVAILABLE and Failed without speech until the language changes (8.7)" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            h.engine.unavailableTags += "ru-RU"
            h.voice.readiness(Language.RU) shouldBe TtsReadiness.UNAVAILABLE
            val result = h.speak(language = Language.RU)
            runCurrent()

            result.await() shouldBe SpeakResult.Failed
            h.engine.spoken.shouldBeEmpty()
            h.focus.requests shouldBe 0

            h.voice.readiness(Language.EN) shouldBe TtsReadiness.READY
        }
    }

    "PRIVATE_ONLY during init fails at once without waiting; ANY waits up to 1 s (8.9)" {
        runTest {
            val h = Harness(this)
            val private = h.speak()
            private.await() shouldBe SpeakResult.Failed

            val evening = h.speak("Как прошёл день?", output = OutputRoute.ANY)
            h.advance(TtsVoiceOutput.INIT_WAIT_MS - 1)
            evening.isCompleted shouldBe false
            h.advance(1)
            evening.await() shouldBe SpeakResult.Failed
            h.engine.spoken.shouldBeEmpty()
        }
    }

    "ANY arriving during init starts as soon as the engine is ready" {
        runTest {
            val h = Harness(this)
            val result = h.speak(output = OutputRoute.ANY)
            h.advance(400)
            h.engine.ready()
            h.engine.spoken shouldHaveSize 1
            h.engine.started()
            h.engine.done()
            runCurrent()
            result.await() shouldBe SpeakResult.Completed
        }
    }

    "init over 5 s: UNAVAILABLE, late init ignored, reset with a new 5 s init on language change (8.7)" {
        runTest {
            val h = Harness(this)
            h.voice.readiness(Language.UK) shouldBe TtsReadiness.INITIALIZING
            h.advance(TtsVoiceOutput.INIT_TIMEOUT_MS)
            h.voice.readiness(Language.UK) shouldBe TtsReadiness.UNAVAILABLE

            val lateInit = h.engine.onReady!!
            lateInit(true)
            h.voice.readiness(Language.UK) shouldBe TtsReadiness.UNAVAILABLE
            h.speak(output = OutputRoute.ANY).await() shouldBe SpeakResult.Failed
            h.engine.spoken.shouldBeEmpty()

            h.voice.readiness(Language.EN) shouldBe TtsReadiness.INITIALIZING
            h.engine.inits shouldBe 2
            h.engine.shutdown shouldBe true
            lateInit(true)
            h.voice.readiness(Language.EN) shouldBe TtsReadiness.INITIALIZING
            h.engine.ready()
            h.voice.readiness(Language.EN) shouldBe TtsReadiness.READY

            val result = h.speak("You did well.", Language.EN)
            h.engine.spoken.last().tag shouldBe "en-US"
            h.engine.started()
            h.engine.done()
            runCurrent()
            result.await() shouldBe SpeakResult.Completed
        }
    }

    "engine refusal gives UNAVAILABLE until the language changes" {
        runTest {
            val h = Harness(this)
            h.voice.readiness(Language.UK)
            h.engine.ready(false)
            h.voice.readiness(Language.UK) shouldBe TtsReadiness.UNAVAILABLE
            h.advance(60_000)
            h.voice.readiness(Language.UK) shouldBe TtsReadiness.UNAVAILABLE
            h.voice.readiness(Language.RU) shouldBe TtsReadiness.INITIALIZING
            h.engine.ready()
            h.voice.readiness(Language.RU) shouldBe TtsReadiness.READY
        }
    }

    "synthesis error gives Failed and is not spoken again (8.8)" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak()
            h.engine.started()
            h.engine.error()
            runCurrent()
            result.await() shouldBe SpeakResult.Failed
            h.advance(10_000)
            h.engine.spoken shouldHaveSize 1
            h.voice.speaking.value shouldBe false
        }
    }

    "PRIVATE_ONLY with a non-private route is not spoken at all (8.3)" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            h.route = SPEAKER_ROUTE
            h.speak().await() shouldBe SpeakResult.RouteLost
            h.engine.spoken.shouldBeEmpty()
            h.focus.requests shouldBe 0

            val evening = h.speak("Как прошёл день?", output = OutputRoute.ANY)
            h.engine.spoken shouldHaveSize 1
            h.engine.started()
            h.engine.done()
            runCurrent()
            evening.await() shouldBe SpeakResult.Completed
        }
    }

    "private route lost during PRIVATE_ONLY speech stops the engine at once, RouteLost, no continuation (8.4)" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak()
            h.engine.started()
            h.engine.range(10)
            h.route = SPEAKER_ROUTE
            h.voice.onPrivateRouteLost()
            runCurrent()

            result.await() shouldBe SpeakResult.RouteLost
            h.engine.stops shouldBe 1
            h.voice.speaking.value shouldBe false
            h.focus.abandons shouldBe 1
            h.focus.change(FocusChange.GAIN)
            h.advance(10_000)
            h.engine.spoken shouldHaveSize 1
        }
    }

    "ANY speech (evening) is not interrupted by unplugging headphones (D9)" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak("Как прошёл день?", output = OutputRoute.ANY)
            h.engine.started()
            h.route = SPEAKER_ROUTE
            h.voice.onPrivateRouteLost()
            runCurrent()

            result.isCompleted shouldBe false
            h.engine.stops shouldBe 0
            h.voice.speaking.value shouldBe true
            h.engine.done()
            runCurrent()
            result.await() shouldBe SpeakResult.Completed
        }
    }

    "transient focus loss pauses and the rest is spoken right after focus returns (5.9)" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak()
            h.engine.started()
            h.engine.range(8)
            h.focus.change(FocusChange.TRANSIENT_LOSS)
            h.engine.stops shouldBe 1
            h.voice.speaking.value shouldBe false

            h.advance(30_000)
            h.focus.change(FocusChange.GAIN)
            h.engine.spoken shouldHaveSize 2
            h.engine.spoken[1].text shouldBe PROMPT.substring(8)
            h.engine.started()
            h.engine.done()
            runCurrent()
            result.await() shouldBe SpeakResult.Completed
        }
    }

    "focus regained with a non-private route gives RouteLost without resuming (5.9, 8.3)" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak()
            h.engine.started()
            h.focus.change(FocusChange.TRANSIENT_LOSS)
            h.route = SPEAKER_ROUTE
            h.focus.change(FocusChange.GAIN)
            runCurrent()

            result.await() shouldBe SpeakResult.RouteLost
            h.engine.spoken shouldHaveSize 1
            h.focus.abandons shouldBe 1
        }
    }

    "delayed focus granted after the route became non-private gives RouteLost" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            h.focus.result = FocusRequestResult.DELAYED
            val result = h.speak()
            h.engine.spoken.shouldBeEmpty()
            h.route = SPEAKER_ROUTE
            h.focus.change(FocusChange.GAIN)
            runCurrent()
            result.await() shouldBe SpeakResult.RouteLost
            h.engine.spoken.shouldBeEmpty()
        }
    }

    "focus denied or lost for good gives Failed" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            h.focus.result = FocusRequestResult.FAILED
            h.speak().await() shouldBe SpeakResult.Failed
            h.engine.spoken.shouldBeEmpty()

            h.focus.result = FocusRequestResult.GRANTED
            val lost = h.speak()
            h.engine.started()
            h.focus.change(FocusChange.LOSS)
            runCurrent()
            lost.await() shouldBe SpeakResult.Failed
            h.engine.stops shouldBe 1
            h.engine.spoken shouldHaveSize 1
        }
    }

    "speech that does not start within 3 s is reported as not started" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak()
            h.advance(TtsVoiceOutput.START_TIMEOUT_MS)
            result.await() shouldBe SpeakResult.NotStarted
            h.engine.stops shouldBe 1
            h.focus.abandons shouldBe 1
        }
    }

    "stop ends the prompt and a paused prompt is not resumed afterwards" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak()
            h.engine.started()
            h.focus.change(FocusChange.TRANSIENT_LOSS)
            h.voice.stop()
            runCurrent()
            result.await() shouldBe SpeakResult.Failed
            h.focus.change(FocusChange.GAIN)
            h.engine.spoken shouldHaveSize 1
        }
    }
})
