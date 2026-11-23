package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.OutputRoute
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
    val fallback = FakeFallbackNotifier(main)
    val muted = mutableListOf<Boolean>()
    val gate = RecognitionGate({ muted += it }, main)
    val voice = TtsVoiceOutput(engine, focus, fallback, { params }, main, gate)

    fun speak(text: String = PROMPT, language: Language = Language.UK): Deferred<SpeakResult> =
        scope.async { voice.speak(text, language, OutputRoute.PRIVATE_ONLY) }.also { scope.runCurrent() }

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

    "missing voice for the language shows the full text at once without speech" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            h.engine.unavailableTags += "ru-RU"
            val result = h.speak(language = Language.RU)
            runCurrent()

            result.await() shouldBe SpeakResult.Failed
            h.fallback.shown shouldBe listOf(PROMPT to 0L)
            h.engine.spoken.shouldBeEmpty()
        }
    }

    "engine not ready in 5 s: prompts fall back to a notification within 2 s, late init is ignored" {
        runTest {
            val h = Harness(this)
            val first = h.speak()
            h.advance(TtsVoiceOutput.INIT_WAIT_MS)
            first.await() shouldBe SpeakResult.Failed
            h.fallback.shown shouldBe listOf(PROMPT to 1_000L)

            h.advance(4_000)
            h.engine.ready(true)
            val second = h.speak("Ты справился.")
            runCurrent()
            second.await() shouldBe SpeakResult.Failed
            h.fallback.shown.last() shouldBe ("Ты справился." to 5_000L)
            h.engine.spoken.shouldBeEmpty()
        }
    }

    "readiness: INITIALIZING until init, READY after it, UNAVAILABLE after the 5 s timeout (8.7, 8.9)" {
        runTest {
            val h = Harness(this)
            h.voice.readiness(Language.UK) shouldBe TtsReadiness.INITIALIZING
            h.engine.ready()
            h.voice.readiness(Language.UK) shouldBe TtsReadiness.READY
            h.voice.readiness(Language.EN) shouldBe TtsReadiness.READY

            val late = Harness(this)
            late.advance(TtsVoiceOutput.INIT_TIMEOUT_MS)
            late.engine.ready(true)
            late.voice.readiness(Language.RU) shouldBe TtsReadiness.UNAVAILABLE
        }
    }

    "prompt arriving during init starts as soon as the engine is ready" {
        runTest {
            val h = Harness(this)
            val result = h.speak()
            h.advance(400)
            h.engine.ready()
            h.engine.spoken shouldHaveSize 1
            h.engine.started()
            h.engine.done()
            runCurrent()
            result.await() shouldBe SpeakResult.Completed
            h.fallback.shown.shouldBeEmpty()
        }
    }

    "synthesis error shows the notification and is not spoken again" {
        runTest {
            val h = Harness(this)
            h.engine.ready()
            val result = h.speak()
            h.engine.started()
            h.engine.error()
            runCurrent()
            result.await() shouldBe SpeakResult.Failed
            h.fallback.shown shouldBe listOf(PROMPT to 0L)
            h.advance(10_000)
            h.engine.spoken shouldHaveSize 1
            h.voice.speaking.value shouldBe false
        }
    }

    "transient focus loss pauses and the rest is spoken right after focus returns" {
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
            h.fallback.shown.shouldBeEmpty()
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
