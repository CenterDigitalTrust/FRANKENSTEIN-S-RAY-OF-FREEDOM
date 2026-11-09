package app.companion.core.filter

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class TextFilterHelpersTest : StringSpec({
    "sentence count: terminators and end of text" {
        SentenceSplitter.count("") shouldBe 0
        SentenceSplitter.count("Сделай паузу") shouldBe 1
        SentenceSplitter.count("Похоже, тяжело. Сделай паузу!") shouldBe 2
        SentenceSplitter.count("Что важно? Позвони куратору") shouldBe 2
    }

    "ellipsis counts as one end" {
        SentenceSplitter.count("Возможно... Отойди.") shouldBe 2
        SentenceSplitter.count("Возможно… Отойди?!") shouldBe 2
    }

    "phone scanner normalizes digits" {
        PhoneNumberScanner().scan("Звони +38 (044) 123-45-67 или 112.") shouldContainExactly
            listOf("380441234567", "112")
    }

    "phone scanner ignores short digit groups" {
        PhoneNumberScanner().scan("через 5 минут, в 10").shouldBeEmpty()
    }
})
