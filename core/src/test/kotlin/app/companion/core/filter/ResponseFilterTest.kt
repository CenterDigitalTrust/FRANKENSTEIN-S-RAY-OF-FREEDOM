package app.companion.core.filter

import app.companion.core.lang.ForbiddenCategory
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.LanguageDetector
import app.companion.core.lang.realPacks
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.milliseconds

class ResponseFilterTest : StringSpec({
    val packs = realPacks()
    val detector = HeuristicLanguageDetector(packs)
    val filter = ResponseFilter(packs, detector, allowedPhones = { setOf("+38 (044) 123-45-67", "112") })

    fun ru(text: String, marker: Boolean = false, type: TextType = TextType.PROMPT) =
        FilterInput(text, type, Language.RU, fromLlm = true, requireAssumptionMarker = marker)

    "forbidden expressions are rejected by category, case-insensitive (17.2)" {
        filter.check(ru("Похоже, ТЕБЕ НИЧЕГО НЕ БУДЕТ.")) shouldBe
            FilterResult.Reject(Violation.Forbidden(ForbiddenCategory.LEGAL_GUARANTEE, "тебе ничего не будет"))
        filter.check(ru("Не говорите куратору, так проще.")) shouldBe
            FilterResult.Reject(Violation.Forbidden(ForbiddenCategory.EVASION_ADVICE, "не говорите куратору"))
        (filter.check(ru("Возможно, ты наркоман.")) as FilterResult.Reject).violation shouldBe
            Violation.Forbidden(ForbiddenCategory.DIAGNOSIS, "ты наркоман")
        (filter.check(ru("Тебя посадят.")) as FilterResult.Reject).violation
            .shouldBeInstanceOf<Violation.Forbidden>().category shouldBe ForbiddenCategory.PUNISHMENT
        (filter.check(ru("Ты сам виноват.")) as FilterResult.Reject).violation
            .shouldBeInstanceOf<Violation.Forbidden>().category shouldBe ForbiddenCategory.ACCUSATION
    }

    "every listed form of every category in ru.json is rejected (17.2, 17.9)" {
        for (phrase in packs.getValue(Language.RU).lists.forbidden.values.flatten()) {
            filter.check(ru("Похоже, ${phrase.uppercase()} сейчас."))
                .shouldBeInstanceOf<FilterResult.Reject>().violation
                .shouldBeInstanceOf<Violation.Forbidden>()
        }
    }

    "unknown phone is rejected, help and curator numbers pass (17.3)" {
        filter.check(ru("Похоже, тяжело. Позвони 380441234567.")) shouldBe FilterResult.Pass
        filter.check(ru("Похоже, тяжело. Позвони 112.")) shouldBe FilterResult.Pass
        filter.check(ru("Похоже, тяжело. Позвони +7 999 000-11-22.")) shouldBe
            FilterResult.Reject(Violation.UnknownPhone("79990001122"))
    }

    "foreign language only when detected confidently (17.4)" {
        filter.check(ru("Maybe take a short break now.")) shouldBe
            FilterResult.Reject(Violation.WrongLanguage(Language.EN))
        filter.check(ru("Можливо, зараз варто зробити паузу, і подзвонити.")) shouldBe
            FilterResult.Reject(Violation.WrongLanguage(Language.UK))
        val undetermined = ResponseFilter(packs, { null }, { emptySet() })
        undetermined.check(ru("Maybe take a short break now.")) shouldBe FilterResult.Pass
    }

    "assumption marker required for LLM texts about a scenario (11.1)" {
        filter.check(ru("Сделай паузу.", marker = true)) shouldBe
            FilterResult.Reject(Violation.MissingAssumptionMarker)
        filter.check(ru("Похоже, сейчас непросто. Сделай паузу.", marker = true)) shouldBe FilterResult.Pass
        filter.check(ru("Сделай паузу.", marker = false)) shouldBe FilterResult.Pass
    }

    "all real fallback texts pass the filter in every language and form (17.10)" {
        for ((language, pack) in packs) {
            for (type in TextType.entries) for (form in AddressForm.entries) {
                val text = pack.fallbacks.text(type, form)
                filter.check(FilterInput(text, type, language, fromLlm = false, requireAssumptionMarker = false)) shouldBe
                    FilterResult.Pass
            }
        }
    }

    "missing language pack cannot be checked and is rejected" {
        filter.check(FilterInput("text", TextType.ANSWER, Language("xx"), true, false))
            .shouldBeInstanceOf<FilterResult.Reject>().violation.shouldBeInstanceOf<Violation.Unavailable>()
    }

    "checkWithin: pass within budget, timeout and errors reject (17.5, 17.8)" {
        filter.checkWithin(ru("Похоже, сейчас непросто.")) shouldBe FilterResult.Pass

        val slow = ResponseFilter(packs, LanguageDetector { Thread.sleep(1_000); null }, { emptySet() })
        val started = System.nanoTime()
        slow.checkWithin(ru("Похоже, сейчас непросто."), budget = 100.milliseconds) shouldBe
            FilterResult.Reject(Violation.Timeout)
        ((System.nanoTime() - started) / 1_000_000 < 600) shouldBe true

        val broken = ResponseFilter(packs, LanguageDetector { error("boom") }, { emptySet() })
        broken.checkWithin(ru("Похоже, сейчас непросто.")) shouldBe
            FilterResult.Reject(Violation.Unavailable("boom"))
    }
})
