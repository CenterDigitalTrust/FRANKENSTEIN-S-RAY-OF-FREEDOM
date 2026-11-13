package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.RecognizerRetryPolicy
import app.companion.core.speech.SpeechStatus
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class SpeechDecisionsTest : StringSpec({

    "locale tags for supported languages" {
        recognizerLocaleTag(Language("uk")) shouldBe "uk-UA"
        recognizerLocaleTag(Language("ru")) shouldBe "ru-RU"
        recognizerLocaleTag(Language("en")) shouldBe "en-US"
        recognizerLocaleTag(Language("de")) shouldBe null
    }

    "error decisions follow the retry policy" {
        val policy = RecognizerRetryPolicy()
        decideAfterError(RecognizerErrorKind.NORMAL_END, policy) shouldBe EngineAction.Restart(0, recreate = false)
        decideAfterError(RecognizerErrorKind.MIC_BUSY, policy) shouldBe EngineAction.WaitForMic(MIC_BUSY_RETRY_MS)
        decideAfterError(RecognizerErrorKind.LANGUAGE_UNAVAILABLE, policy) shouldBe EngineAction.LanguageUnavailable
        decideAfterError(RecognizerErrorKind.FAILURE, policy) shouldBe EngineAction.Restart(500, recreate = true)
        decideAfterError(RecognizerErrorKind.FAILURE, policy) shouldBe EngineAction.Restart(500, recreate = true)
        decideAfterError(RecognizerErrorKind.FAILURE, policy) shouldBe EngineAction.GiveUp
    }

    "FragmentAssembler holds back the last partial word and never repeats" {
        val a = FragmentAssembler()
        a.partial("one") shouldBe null
        a.partial("one two") shouldBe "one"
        a.partial("one two three") shouldBe "two"
        a.final("one two three") shouldBe "three"
        a.final("") shouldBe null
        a.partial("next phrase") shouldBe "next"
    }

    "language support classification" {
        LanguageSupportRules.classify("uk-UA", listOf("uk_UA"), emptyList(), emptyList()) shouldBe
            LanguageSupport.INSTALLED
        LanguageSupportRules.classify("uk-UA", listOf("uk"), emptyList(), emptyList()) shouldBe
            LanguageSupport.INSTALLED
        LanguageSupportRules.classify("ru-RU", listOf("en-US"), listOf("ru-RU"), emptyList()) shouldBe
            LanguageSupport.DOWNLOADABLE
        LanguageSupportRules.classify("en-US", emptyList(), emptyList(), listOf("en-US")) shouldBe
            LanguageSupport.DOWNLOADABLE
        LanguageSupportRules.classify("uk-UA", listOf("uk-RU-x"), emptyList(), listOf("en-US")) shouldBe
            LanguageSupport.UNSUPPORTED
        LanguageSupportRules.toStatus(LanguageSupport.INSTALLED) shouldBe null
        LanguageSupportRules.toStatus(LanguageSupport.DOWNLOADABLE) shouldBe SpeechStatus.UNAVAILABLE_LANGUAGE
        LanguageSupportRules.toStatus(LanguageSupport.UNSUPPORTED) shouldBe SpeechStatus.UNAVAILABLE_LANGUAGE
    }
})
