package app.companion.core.lang

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class PhraseMatcherTest : StringSpec({
    "tokens: lowercase, apostrophes unified, hyphens kept, punctuation split" {
        TextNormalizer.tokens("Пам’ятай, ПАМʼЯТАЙ! Що-небудь — ok?") shouldContainExactly
            listOf("пам'ятай", "пам'ятай", "що-небудь", "ok")
    }

    "tokens: NFC composes decomposed letters" {
        TextNormalizer.tokens("\u0418\u0306о") shouldContainExactly listOf("\u0439о")
    }

    "matcher does not match inside other words" {
        val m = PhraseMatcher(listOf("скрой", "пить"))
        m.containsAny("Раскрой карты и не пропить бы") shouldBe false
        m.findAll("Скрой это. Не пить!") shouldContainExactly listOf("скрой", "пить")
    }

    "multi-word phrase matches only as a contiguous sequence" {
        val m = PhraseMatcher(listOf("тебе ничего не будет"))
        m.containsAny("Тебе, ничего не будет!") shouldBe true
        m.containsAny("тебе точно ничего не будет") shouldBe false
    }
})
