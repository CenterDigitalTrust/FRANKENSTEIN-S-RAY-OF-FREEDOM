package app.companion.core.lang

import app.companion.core.model.Language
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class HeuristicLanguageDetectorTest : StringSpec({
    val detector = HeuristicLanguageDetector(realPacks())

    "Latin script is English" {
        detector.detect("Take a short break.") shouldBe Language.EN
    }

    "Ukrainian-only letters give uk" {
        detector.detect("Що для тебе зараз важливо?") shouldBe Language.UK
        detector.detect("Ґанок") shouldBe Language.UK
    }

    "Russian-only letters give ru" {
        detector.detect("Сделай паузу и выйди.") shouldBe Language.RU
        detector.detect("Ещё") shouldBe Language.RU
    }

    "without marker letters stopwords decide" {
        detector.detect("Что это, как сейчас?") shouldBe Language.RU
    }

    "undetermined text gives null" {
        detector.detect("") shouldBe null
        detector.detect("123 !!!") shouldBe null
        detector.detect("Привет") shouldBe null
        // Буквы обоих языков и нет стоп-слов: язык не определён.
        detector.detect("ї ы") shouldBe null
    }
})
