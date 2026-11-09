package app.companion.core.filter

import app.companion.core.filter.FormatViolation.ActionCount
import app.companion.core.filter.FormatViolation.MissingSituation
import app.companion.core.filter.FormatViolation.NotImperative
import app.companion.core.filter.FormatViolation.TooManySentences
import app.companion.core.filter.FormatViolation.TooManySupports
import app.companion.core.filter.FormatViolation.WordCount
import app.companion.core.lang.realPacks
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.model.Language.Companion.EN
import app.companion.core.model.Language.Companion.RU
import app.companion.core.model.Language.Companion.UK
import app.companion.core.scenario.ScenarioFile
import app.companion.core.scenario.ScenarioParser
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import java.io.File

private val scenariosDir = File(System.getProperty("companion.scenariosDir") ?: "../scenarios")
private val configDir = File(System.getProperty("companion.configDir") ?: "../config")

class FormatCheckerTest : StringSpec({
    val packs = realPacks()
    val checker = FormatChecker(packs)

    "valid prompts pass in ru, uk, en" {
        listOf(
            RU to "Похоже, вечер напряжённый. Позвони куратору.",
            UK to "Схоже, вечір напружений. Зателефонуй куратору.",
            EN to "It seems the evening is tense. Call your officer.",
        ).forEach { (lang, text) ->
            val r = checker.checkPrompt(text, lang)
            r.violations.shouldBeEmpty()
            r.ok shouldBe true
        }
    }

    "more than two sentences is TooManySentences" {
        checker.checkPrompt("Похоже, тяжело. Возможно, ты устал. Сделай паузу.", RU).violations shouldContainExactly
            listOf(TooManySentences(3))
        checker.checkPrompt("Схоже, важко. Можливо, ти втомився. Зроби паузу.", UK).violations shouldContainExactly
            listOf(TooManySentences(3))
        checker.checkPrompt("It seems hard. Maybe you are tired. Take a pause.", EN).violations shouldContainExactly
            listOf(TooManySentences(3))
    }

    "actions are counted by lemma: two forms of one lemma are one action" {
        val r = checker.checkPrompt("Уйди. Уйдите оттуда.", RU)
        r.actions shouldContainExactly listOf("уйти")
        r.ok shouldBe true
    }

    "zero or two actions is ActionCount(n)" {
        checker.checkPrompt("Похоже, вечер напряжённый.", RU).violations shouldContainExactly listOf(ActionCount(0))
        checker.checkPrompt("Відійди і зателефонуй куратору.", UK).violations shouldContainExactly listOf(ActionCount(2))
        checker.checkPrompt("Step away and call your officer.", EN).violations shouldContainExactly listOf(ActionCount(2))
    }

    "action form inside another word does not count" {
        checker.containsAction("Пошли сообщение заранее.", RU) shouldBe false   // «уйди» etc. absent
        checker.containsAction("Recall the plan.", EN) shouldBe false            // «call» inside «recall»
        checker.containsAction("Напиши куратору.", RU) shouldBe true
        checker.containsAction("Подзвони близькій людині.", UK) shouldBe true
        checker.containsAction("Text a trusted person.", EN) shouldBe true
    }

    "more than one support is TooManySupports" {
        checker.checkPrompt("Позвони куратору или адвокату.", RU).violations shouldContainExactly listOf(TooManySupports(2))
        checker.checkPrompt("Зателефонуй куратору або адвокату.", UK).violations shouldContainExactly listOf(TooManySupports(2))
        checker.checkPrompt("Call your officer or your lawyer.", EN).violations shouldContainExactly listOf(TooManySupports(2))
    }

    "valid recommendations pass with the situation named" {
        checker.checkRecommendation("Позвони куратору, если снова позовут старые знакомые.", RU, listOf("старые знакомые"))
            .violations.shouldBeEmpty()
        checker.checkRecommendation("Зателефонуй куратору, якщо знову покличуть старі знайомі.", UK, listOf("старі знайомі"))
            .violations.shouldBeEmpty()
        checker.checkRecommendation("Call your officer if old friends call you out again.", EN, listOf("old friends"))
            .ok shouldBe true
        checker.checkRecommendation("Сделай паузу перед сном.", RU, null).situationNamed shouldBe null
    }

    "recommendation not starting with an imperative is NotImperative" {
        checker.checkRecommendation("Завтра позвони куратору.", RU, null).violations shouldContainExactly
            listOf(NotImperative("завтра"))
        checker.checkRecommendation("Завтра зателефонуй куратору.", UK, null).violations shouldContainExactly
            listOf(NotImperative("завтра"))
        checker.checkRecommendation("Tomorrow call your officer.", EN, null).violations shouldContainExactly
            listOf(NotImperative("tomorrow"))
    }

    "recommendation word count must be 1..30" {
        val long = "Позвони куратору " + List(29) { "сегодня" }.joinToString(" ")
        checker.checkRecommendation(long, RU, null).violations shouldContainExactly listOf(WordCount(31))
        checker.checkRecommendation("", EN, null).violations shouldContainExactly
            listOf(ActionCount(0), WordCount(0), NotImperative(null))
        checker.checkRecommendation("Подзвони.", UK, null).ok shouldBe true
    }

    "recommendation without the required situation is MissingSituation" {
        checker.checkRecommendation("Позвони куратору вечером.", RU, listOf("алкоголь", "выпивка")).violations shouldContainExactly
            listOf(MissingSituation)
        checker.checkRecommendation("Зателефонуй куратору ввечері.", UK, listOf("алкоголь")).violations shouldContainExactly
            listOf(MissingSituation)
        checker.checkRecommendation("Call your officer tonight.", EN, listOf("alcohol")).violations shouldContainExactly
            listOf(MissingSituation)
    }

    "recommendation with two actions is ActionCount(2)" {
        checker.checkRecommendation("Уйди и позвони куратору.", RU, null).violations shouldContainExactly listOf(ActionCount(2))
    }

    "report: real static prompts against format 23.1 (drafts, violations are listed, not failed)" {
        val parser = ScenarioParser(
            requiredLanguages = setOf(UK, RU, EN),
            languagePacks = packs,
            allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
            knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
        )
        val result = parser.parse(
            scenariosDir.listFiles().orEmpty().filter { it.isFile }.map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) },
        )
        result.errors.shouldBeEmpty()
        result.scenarios shouldHaveSize 14

        val lines = mutableListOf<String>()
        var checked = 0
        for (s in result.scenarios) {
            val variants = listOf("staticPrompt" to s.staticPrompt) +
                listOfNotNull(s.staticPromptWithoutHelpline?.let { "staticPromptWithoutHelpline" to it })
            for ((field, byLang) in variants) for ((lang: Language, v) in byLang) for (form in AddressForm.entries) {
                if (form == AddressForm.FORMAL && v.formal == null) continue
                val text = v.forForm(form)
                val r = checker.checkPrompt(text, lang)
                checked++
                if (!r.ok) lines += "${s.id.value} $field $lang $form ${r.violations} actions=${r.actions} supports=${r.supports}: $text"
            }
        }
        val report = "FormatChecker report: $checked prompts checked, ${lines.size} violate 23.1\n" + lines.joinToString("\n")
        println(report)
        File("build/format-report.txt").apply { parentFile.mkdirs() }.writeText(report, Charsets.UTF_8)
        (checked > 0) shouldBe true
    }
})
