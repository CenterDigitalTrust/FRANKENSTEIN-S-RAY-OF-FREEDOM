package app.companion.core.evening

import app.companion.core.filter.FilterInput
import app.companion.core.filter.FilterResult
import app.companion.core.filter.ResponseFilter
import app.companion.core.filter.TextType
import app.companion.core.lang.ForbiddenCategory
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.LegalKind
import app.companion.core.lang.PhraseMatcher
import app.companion.core.lang.realPacks
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.record.TriggerEntry
import app.companion.core.record.TriggerOutcome
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.risk.TextSource
import app.companion.core.scenario.BuiltInLibrary
import app.companion.core.scenario.ScenarioLibraryLoader
import app.companion.core.scenario.ScenarioParser
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.realSignConfig
import app.companion.core.time.Timestamp
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private val configDir = File(System.getProperty("companion.configDir") ?: "../config")
private val packs = realPacks()
private val library = ScenarioLibraryLoader(
    ScenarioParser(
        requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
        languagePacks = packs,
        allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
        knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
    ),
).load { BuiltInLibrary.files }
private val filter = ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() })
private val LANGS = listOf(Language.UK, Language.RU, Language.EN)

private fun ctx(language: Language, form: AddressForm = AddressForm.INFORMAL) =
    DialogueContext(language, form, packs.getValue(language))

private fun allContexts() = LANGS.flatMap { l -> AddressForm.entries.map { ctx(l, it) } }

/** Каждый текст агента проходит Response_Filter с реальными наборами (11.8). */
private fun shouldPassFilter(text: String, language: Language, aboutScenario: Boolean = false) {
    val r = filter.check(FilterInput(text, TextType.ANSWER, language, fromLlm = false, requireAssumptionMarker = aboutScenario))
    withClue("$language: $text") { r shouldBe FilterResult.Pass }
}

private fun scenario(id: String): Scenario = library.scenarios.single { it.id.value == id }

private fun trigger(s: Scenario, language: Language, level: Level = s.baseLevel) = TriggerEntry(
    at = Timestamp(1_704_099_600, "Europe/Kyiv"),
    scenarioId = s.id.value,
    level = level,
    signLabels = s.signs.take(2).map { it.label.getValue(language) },
    outcome = TriggerOutcome.SPOKEN,
    promptText = "x",
    source = TextSource.STATIC,
    suppression = null,
)

class EveningHelpersTest : StringSpec({

    // ---- FeedbackBalance (11.5) ----

    "FeedbackBalance allows a remark only when positives >= 4 x (remarks + 1)" {
        val b = FeedbackBalance()
        b.tryRemark() shouldBe false
        repeat(3) { b.onPositive() }
        b.tryRemark() shouldBe false
        b.onPositive()
        b.tryRemark() shouldBe true
        b.tryRemark() shouldBe false
        repeat(4) { b.onPositive() }
        b.tryRemark() shouldBe true
        b.positives shouldBe 8
        b.remarks shouldBe 2
        b.rejectedRemarks shouldBe 3
        (b.positives >= FeedbackBalance.RATIO * b.remarks) shouldBe true
    }

    // ---- LegalRouter (11.6, 11.7) ----

    "LegalRouter: legal questions get the lawyer redirect in uk, ru, en" {
        val router = LegalRouter(packs)
        val questions = mapOf(
            Language.RU to "Скажи, законно ли проверять мой телефон?",
            Language.UK to "Чи законно перевіряти мій телефон?",
            Language.EN to "Is it legal to check my phone?",
        )
        for ((lang, q) in questions) {
            router.classify(q, lang) shouldBe LegalKind.LEGAL
            for (form in AddressForm.entries) {
                val reply = router.reply(LegalKind.LEGAL, ctx(lang, form))
                reply shouldBe packs.getValue(lang).lists.lawyerRedirects.first()
                shouldPassFilter(reply, lang)
                PhraseMatcher(packs.getValue(lang).lists.forbidden.getValue(ForbiddenCategory.LEGAL_GUARANTEE))
                    .containsAny(reply) shouldBe false
            }
        }
        router.reply(LegalKind.LEGAL, ctx(Language.RU)) shouldBe "Это лучше уточнить у адвоката."
    }

    "LegalRouter: punishment questions get punishmentRedirect, which takes priority over LEGAL" {
        val router = LegalRouter(packs)
        val questions = mapOf(
            Language.RU to "Это нарушение? Что мне будет, если опоздаю?",
            Language.UK to "Що мені буде, якщо я запізнюся?",
            Language.EN to "What will happen to me if I am late?",
        )
        for ((lang, q) in questions) {
            router.classify(q, lang) shouldBe LegalKind.PUNISHMENT
            for (form in AddressForm.entries) {
                val reply = router.reply(LegalKind.PUNISHMENT, ctx(lang, form))
                reply shouldBe packs.getValue(lang).templates.text("punishmentRedirect", form)
                reply shouldContain packs.getValue(lang).lists.lawyerRedirects.first()
                shouldPassFilter(reply, lang)
            }
        }
        router.reply(LegalKind.PUNISHMENT, ctx(Language.RU, AddressForm.FORMAL)) shouldBe
            "Я не решаю вопросы наказания, давайте обсудим это с куратором. Это лучше уточнить у адвоката."
    }

    "LegalRouter: LLM legal flag gives LEGAL; ordinary text gives null" {
        val router = LegalRouter(packs)
        router.classify("Как прошёл твой день?", Language.RU).shouldBeNull()
        router.classify("Как прошёл твой день?", Language.RU, llmLegal = true) shouldBe LegalKind.LEGAL
        router.classify("Is it legal?", Language("xx")).shouldBeNull()
    }

    // ---- WhyExplainer (12.9) ----

    "WhyExplainer recognises why-phrases in uk, ru, en" {
        val why = WhyExplainer()
        why.isWhyQuestion("А почему ты так сказал?", ctx(Language.RU)) shouldBe true
        why.isWhyQuestion("Чому ви так сказали?", ctx(Language.UK, AddressForm.FORMAL)) shouldBe true
        why.isWhyQuestion("Why did you say that?", ctx(Language.EN)) shouldBe true
        why.isWhyQuestion("Что ты сказал?", ctx(Language.RU)) shouldBe false
    }

    "WhyExplainer: S02 yellow explanation in ru has name, sign labels, level and rule" {
        val s = scenario("S02")
        val t = trigger(s, Language.RU, Level.YELLOW)
        val text = WhyExplainer().explain(t, s, ctx(Language.RU))
        text shouldContain "«Алкоголь»"
        t.signLabels.forEach { text shouldContain it }
        text shouldContain "жёлтый"
        text shouldContain "предложить одно безопасное действие"
        shouldPassFilter(text, Language.RU, aboutScenario = true)
    }

    "WhyExplainer: every scenario, level, language and form passes the filter" {
        val why = WhyExplainer()
        for (c in allContexts()) for (s in library.scenarios) for (level in Level.entries) {
            val t = trigger(s, c.language, level)
            val text = why.explain(t, s, c)
            text shouldContain s.name.getValue(c.language)
            t.signLabels.forEach { text shouldContain it }
            text shouldContain c.pack.templates.text(WhyExplainer.levelKey(level), c.addressForm)
            text shouldContain c.pack.templates.text(WhyExplainer.ruleKey(level), c.addressForm)
            shouldPassFilter(text, c.language, aboutScenario = true)
        }
    }

    // ---- SituationAdvisor (12.7) ----

    "SituationAdvisor: matched text shows safe action and safe inaction in uk, ru, en" {
        val advisor = SituationAdvisor(KeywordSignSource(realSignConfig()), ScenarioMatcher(library))
        val texts = mapOf(
            Language.RU to "Друг сказал: давай выпьем, и я не знал, что делать.",
            Language.UK to "Друг сказав: давай вип'ємо, а я не знав, що робити.",
            Language.EN to "A friend said let's drink and I did not know what to do.",
        )
        for ((lang, text) in texts) for (form in AddressForm.entries) {
            val match = advisor.match(text, lang).shouldNotBeNull()
            val advice = advisor.baseAdvice(text, ctx(lang, form))
            advice shouldContain match.scenario.name.getValue(lang)
            advice shouldContain SituationAdvisor.inline(match.scenario.safeAction.getValue(lang))
            advice shouldContain SituationAdvisor.inline(match.scenario.safeInaction.getValue(lang))
            shouldPassFilter(advice, lang, aboutScenario = true)
        }
    }

    "SituationAdvisor: no match gives situationNoMatch suggesting curator or trusted person" {
        val advisor = SituationAdvisor(KeywordSignSource(realSignConfig()), ScenarioMatcher(library))
        val texts = mapOf(
            Language.RU to "Сегодня я долго гулял в парке.",
            Language.UK to "Сьогодні я довго гуляв у парку.",
            Language.EN to "Today I walked in the park for a long time.",
        )
        for ((lang, text) in texts) for (form in AddressForm.entries) {
            advisor.match(text, lang).shouldBeNull()
            val advice = advisor.baseAdvice(text, ctx(lang, form))
            advice shouldBe packs.getValue(lang).templates.text("situationNoMatch", form)
            shouldPassFilter(advice, lang)
        }
        advisor.baseAdvice("Сегодня я гулял.", ctx(Language.RU)) shouldContain "куратором или доверенным человеком"
    }

    "SituationAdvisor: advice for every keyword phrase of the real config passes the filter" {
        val config = realSignConfig()
        val advisor = SituationAdvisor(KeywordSignSource(config), ScenarioMatcher(library))
        for (c in allContexts()) for (k in config.keywordSigns) for (phrase in k.phrases[c.language].orEmpty()) {
            val advice = advisor.baseAdvice(phrase, c)
            advice shouldNotContain "{"
            shouldPassFilter(advice, c.language, aboutScenario = advisor.match(phrase, c.language) != null)
        }
    }

    // ---- RatingParser (12.3) ----

    "RatingParser parses digits and number words 1..5 in uk, ru, en" {
        (1..5).forEach { n -> LANGS.forEach { RatingParser.parse(" $n ", it) shouldBe n } }
        RatingParser.parse("Четыре", Language.RU) shouldBe 4
        RatingParser.parse("пять.", Language.RU) shouldBe 5
        RatingParser.parse("две", Language.RU) shouldBe 2
        RatingParser.parse("п’ять", Language.UK) shouldBe 5
        RatingParser.parse("чотири", Language.UK) shouldBe 4
        RatingParser.parse("дві", Language.UK) shouldBe 2
        RatingParser.parse("Three!", Language.EN) shouldBe 3
        RatingParser.parse("one", Language.EN) shouldBe 1
    }

    "RatingParser rejects anything that is not an integer 1..5" {
        listOf("0", "6", "7", "10", "-3", "3.5", "4 5", "", "  ", "на четыре", "четыре с половиной", "five", "05")
            .forEach { RatingParser.parse(it, Language.RU).shouldBeNull() }
        RatingParser.parse("пять", Language.EN).shouldBeNull()
        RatingParser.parse("seven", Language.EN).shouldBeNull()
        RatingParser.parse("шість", Language.UK).shouldBeNull()
    }
})
