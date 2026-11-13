package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.SpeechStatus
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class OnDeviceSpeechEngineTest : StringSpec({

    fun setup(): Triple<OnDeviceSpeechEngine, FakeRecognizerFactory, FakeMainThread> {
        val factory = FakeRecognizerFactory()
        val main = FakeMainThread()
        return Triple(OnDeviceSpeechEngine(factory::create, main), factory, main)
    }

    "start uses the recognizer locale tag and reports ACTIVE" {
        val (engine, factory, _) = setup()
        engine.start(Language("uk"))
        factory.last.lastTag shouldBe "uk-UA"
        engine.status.value shouldBe SpeechStatus.ACTIVE
    }

    "fragments are non-empty, without repeats, and rms is forwarded" {
        runTest {
            val (engine, factory, _) = setup()
            val fragments = mutableListOf<String>()
            val rms = mutableListOf<Float>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.fragments.toList(fragments) }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.rms.toList(rms) }
            engine.start(Language("ru"))
            val l = factory.last.listener!!
            l.onPartial("привет")
            l.onPartial("привет как")
            l.onFinal("привет как дела")
            l.onFinal("   ")
            l.onRms(-2.5f)
            fragments shouldBe listOf("привет", "как дела")
            rms shouldBe listOf(-2.5f)
        }
    }

    "NO_MATCH and SPEECH_TIMEOUT restart immediately and are not failures" {
        val (engine, factory, main) = setup()
        engine.start(Language("en"))
        repeat(5) { factory.last.listener!!.onError(RecognizerErrorKind.NORMAL_END) }
        factory.totalStarts shouldBe 6
        repeat(2) {
            factory.last.listener!!.onError(RecognizerErrorKind.FAILURE)
            main.advanceBy(500)
        }
        engine.status.value shouldBe SpeechStatus.ACTIVE
    }

    "failures restart after a delay with a new recognizer; third in a row gives TEMPORARILY_UNAVAILABLE" {
        val (engine, factory, main) = setup()
        engine.start(Language("en"))
        factory.last.listener!!.onError(RecognizerErrorKind.FAILURE)
        factory.created.size shouldBe 1
        main.advanceBy(499)
        factory.totalStarts shouldBe 1
        main.advanceBy(1)
        factory.created.size shouldBe 2
        factory.last.starts shouldBe 1
        factory.last.listener!!.onError(RecognizerErrorKind.FAILURE)
        main.advanceBy(500)
        factory.last.listener!!.onError(RecognizerErrorKind.FAILURE)
        engine.status.value shouldBe SpeechStatus.TEMPORARILY_UNAVAILABLE
        main.advanceBy(10_000)
        factory.totalStarts shouldBe 3
        engine.start(Language("en"))
        factory.totalStarts shouldBe 3
    }

    "a non-empty fragment resets the failure counter" {
        val (engine, factory, main) = setup()
        engine.start(Language("en"))
        repeat(2) {
            factory.last.listener!!.onError(RecognizerErrorKind.FAILURE)
            main.advanceBy(500)
        }
        factory.last.listener!!.onFinal("hello")
        factory.last.listener!!.onError(RecognizerErrorKind.FAILURE)
        engine.status.value shouldBe SpeechStatus.ACTIVE
    }

    "stop then start begins a new session after giving up" {
        val (engine, factory, main) = setup()
        engine.start(Language("en"))
        repeat(3) {
            factory.last.listener!!.onError(RecognizerErrorKind.FAILURE)
            main.advanceBy(500)
        }
        engine.status.value shouldBe SpeechStatus.TEMPORARILY_UNAVAILABLE
        engine.stop()
        engine.start(Language("en"))
        engine.status.value shouldBe SpeechStatus.ACTIVE
    }

    "busy microphone reports MIC_BUSY and retries; audio again clears it" {
        val (engine, factory, main) = setup()
        engine.start(Language("en"))
        factory.last.listener!!.onError(RecognizerErrorKind.MIC_BUSY)
        engine.status.value shouldBe SpeechStatus.MIC_BUSY
        main.advanceBy(MIC_BUSY_RETRY_MS)
        factory.totalStarts shouldBe 2
        engine.status.value shouldBe SpeechStatus.MIC_BUSY
        factory.last.listener!!.onRms(1f)
        engine.status.value shouldBe SpeechStatus.ACTIVE
    }

    "missing offline model or unknown language gives UNAVAILABLE_LANGUAGE" {
        val (engine, factory, _) = setup()
        engine.start(Language("en"))
        factory.last.listener!!.onError(RecognizerErrorKind.LANGUAGE_UNAVAILABLE)
        engine.status.value shouldBe SpeechStatus.UNAVAILABLE_LANGUAGE

        val (other, otherFactory, _) = setup()
        other.start(Language("de"))
        other.status.value shouldBe SpeechStatus.UNAVAILABLE_LANGUAGE
        otherFactory.created.size shouldBe 0
    }

    "callbacks after pause are ignored and pause cancels recognition" {
        runTest {
            val (engine, factory, _) = setup()
            val fragments = mutableListOf<String>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.fragments.toList(fragments) }
            engine.start(Language("en"))
            val stale = factory.last.listener!!
            engine.pause()
            factory.last.cancels shouldBe 1
            engine.status.value shouldBe SpeechStatus.PAUSED
            stale.onFinal("late text")
            stale.onSessionEnded()
            fragments shouldBe emptyList()
            factory.totalStarts shouldBe 1
        }
    }

    "stop destroys the recognizer" {
        val (engine, factory, _) = setup()
        engine.start(Language("en"))
        engine.stop()
        factory.last.destroyed shouldBe true
        engine.status.value shouldBe SpeechStatus.PAUSED
    }
})
