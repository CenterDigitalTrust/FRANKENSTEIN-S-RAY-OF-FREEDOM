package app.companion.core

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.evening.LegalRouter
import app.companion.core.lang.ForbiddenCategory
import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.DialogueContext
import app.companion.core.filter.FilterInput
import app.companion.core.filter.FilterResult
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.filter.SentenceSplitter
import app.companion.core.filter.TextType
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.LangFile
import app.companion.core.lang.LangFileSource
import app.companion.core.lang.LanguageAvailability
import app.companion.core.lang.LanguagePackLoader
import app.companion.core.lang.projectLangSource
import app.companion.core.lang.realPacks
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.scenario.BuiltInLibrary
import app.companion.core.scenario.ScenarioFile
import app.companion.core.scenario.ScenarioLibraryLoader
import app.companion.core.scenario.ScenarioParser
import app.companion.core.scenario.ScenarioPrinter
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.RandomSource
import java.io.File

/**
 * Проверки реального контента `scenarios/`, `lang/`, `config/` (9.2, 9.3, 9.4, 17.10, 19.6, 23.1).
 * Нарушения выводятся списком для редактора и пишутся в `build/content-report.txt`.
 */
private val scenariosDir = File(System.getProperty("companion.scenariosDir") ?: "../scenarios")
private val configDir = File(System.getProperty("companion.configDir") ?: "../config")
private val langDir = File(System.getProperty("companion.langDir") ?: "../lang")
private val REQUIRED = setOf(Language.UK, Language.RU, Language.EN)
private val IDS = (1..14).map { "S%02d".format(it) }

/** Уровни из 9.3: базовый Уровень и повышенный (если есть). */
private val EXPECTED_LEVELS: Map<String, Pair<Level, Level?>> = mapOf(
    "S01" to (Level.YELLOW to null),
    "S02" to (Level.YELLOW to Level.ORANGE),
    "S03" to (Level.ORANGE to null),
    "S04" to (Level.ORANGE to null),
    "S05" to (Level.ORANGE to null),
    "S06" to (Level.YELLOW to Level.ORANGE),
    "S07" to (Level.YELLOW to null),
    "S08" to (Level.YELLOW to null),
    "S09" to (Level.YELLOW to null),
    "S10" to (Level.YELLOW to Level.ORANGE),
    "S11" to (Level.RED to null),
    "S12" to (Level.RED to null),
    "S13" to (Level.YELLOW to null),
    "S14" to (Level.GREEN to null),
)

private fun realFiles(): List<ScenarioFile> = scenariosDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }
    .sortedBy { it.name }.map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) }

private fun parser() = ScenarioParser(
    requiredLanguages = REQUIRED,
    languagePacks = realPacks(),
    allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
    knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
)

private fun realScenarios(): List<Scenario> = parser().parse(realFiles()).also { it.errors.shouldBeEmpty() }.scenarios

private fun report(title: String, lines: List<String>, checked: Int): String {
    val text = "$title: $checked checked, ${lines.size} violations\n" + lines.joinToString("\n")
    println(text)
    File("build/content-report.txt").apply { parentFile.mkdirs() }.appendText(text + "\n\n", Charsets.UTF_8)
    return text
}

class ContentValidationTest : StringSpec({
    "14 scenarios S01–S14 with levels from 9.3, one per file, parsed without errors (9.2, 9.3)" {
        val files = realFiles()
        files shouldHaveSize 14
        val p = parser()
        val perFile = files.map { f ->
            val r = p.parse(listOf(f))
            r.errors.shouldBeEmpty()
            r.scenarios shouldHaveSize 1
            val s = r.scenarios.single()
            f.fileName.startsWith("${s.id.value}-") shouldBe true
            s
        }
        perFile.map { it.id.value } shouldContainExactly IDS
        for (s in perFile) {
            val (base, elevated) = EXPECTED_LEVELS.getValue(s.id.value)
            s.baseLevel shouldBe base
            s.elevation?.level shouldBe elevated
            if (base == Level.RED || elevated == Level.RED) s.escalation shouldBe true
        }
    }

    "every neutral fallback of every language and address form passes ResponseFilter (17.10)" {
        val packs = realPacks()
        packs.keys shouldContainExactly REQUIRED
        val filter = ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() })
        val lines = mutableListOf<String>()
        var checked = 0
        for ((language, pack) in packs) for (type in TextType.entries) for (form in AddressForm.entries) {
            val text = pack.fallbacks.text(type, form)
            val r = filter.check(FilterInput(text, type, language, fromLlm = false, requireAssumptionMarker = false))
            checked++
            if (r != FilterResult.Pass) lines += "$language $type $form $r: $text"
        }
        report("Fallback texts vs ResponseFilter", lines, checked)
        lines.shouldBeEmpty()
    }

    "neutral prompt notification title of every language is short, one line and passes ResponseFilter (8.11)" {
        val packs = realPacks()
        val filter = ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() })
        val lines = mutableListOf<String>()
        var checked = 0
        for (language in REQUIRED) for (form in AddressForm.entries) {
            val title = packs.getValue(language).templates.text(BaseModeTemplates.PROMPT_NOTIFICATION_TITLE, form)
            checked++
            val issues = buildList {
                if (title.isBlank() || title.length > 40) add("length ${title.length}")
                if (title.contains('\n') || title.contains('{')) add("not a plain single line")
                val r = filter.check(FilterInput(title, TextType.PROMPT, language, fromLlm = false, requireAssumptionMarker = false))
                if (r != FilterResult.Pass) add("filter $r")
            }
            if (issues.isNotEmpty()) lines += "$language $form ${issues.joinToString("; ")}: $title"
        }
        report("Prompt notification titles (8.11)", lines, checked)
        packs.getValue(Language.RU).templates.text(BaseModeTemplates.PROMPT_NOTIFICATION_TITLE, AddressForm.INFORMAL) shouldBe
            "Подсказка от Спутника"
        lines.shouldBeEmpty()
    }

    "curator offer of every language and address form is one sentence and passes ResponseFilter (18.3)" {
        val packs = realPacks()
        val filter = ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() })
        val lines = mutableListOf<String>()
        var checked = 0
        for (language in REQUIRED) for (form in AddressForm.entries) {
            val text = packs.getValue(language).templates.text(BaseModeTemplates.CURATOR_OFFER, form)
            checked++
            val issues = buildList {
                val sentences = SentenceSplitter.split(text)
                if (sentences.size != 1) add("sentences=${sentences.size}")
                if (text.contains('\n') || text.contains('{')) add("not a plain single line")
                val r = filter.check(FilterInput(text, TextType.PROMPT, language, fromLlm = false, requireAssumptionMarker = false))
                if (r != FilterResult.Pass) add("filter $r")
            }
            if (issues.isNotEmpty()) lines += "$language $form ${issues.joinToString("; ")}: $text"
        }
        report("Curator offer texts (18.3)", lines, checked)
        checked shouldBe REQUIRED.size * AddressForm.entries.size
        lines.shouldBeEmpty()
    }

    "every static prompt passes format 23.1 (FormatChecker.checkPrompt)" {
        val checker = FormatChecker(realPacks())
        val lines = mutableListOf<String>()
        var checked = 0
        for (s in realScenarios()) {
            val variants = listOf("staticPrompt" to s.staticPrompt) +
                listOfNotNull(s.staticPromptWithoutHelpline?.let { "staticPromptWithoutHelpline" to it })
            for ((field, byLang) in variants) for ((lang, v) in byLang) for (form in AddressForm.entries) {
                if (form == AddressForm.FORMAL && v.formal == null) continue
                val text = v.forForm(form)
                val r = checker.checkPrompt(text, lang)
                checked++
                if (!r.ok) lines += "${s.id.value} $field $lang $form ${r.violations} actions=${r.actions}: $text"
            }
        }
        report("Static prompts vs format 23.1", lines, checked)
        (checked > 0) shouldBe true
        lines.shouldBeEmpty()
    }

    "safe actions start with an imperativeStarts word and hold one action (13.3, base-mode plan)" {
        // Безопасные_действия становятся Рекомендациями Базового_режима (13.2) и должны проходить 13.3.
        val checker = FormatChecker(realPacks())
        val warnings = mutableListOf<String>()
        var checked = 0
        for (s in realScenarios()) for ((lang, text) in s.safeAction) {
            val r = checker.checkRecommendation(text, lang, null)
            checked++
            val issues = buildList {
                if (!r.imperative) add("not imperative start '${r.firstWord}'")
                if (r.actions.size != 1) add("actions=${r.actions}")
            }
            if (issues.isNotEmpty()) warnings += "WARNING ${s.id.value} safeAction $lang ${issues.joinToString("; ")}: $text"
        }
        report("Safe actions vs imperativeStarts / one action", warnings, checked)
        checked shouldBe 14 * REQUIRED.size
        warnings.shouldBeEmpty()
    }

    "BuiltInLibrary equals scenarios/ and loads 14 scenarios" {
        BuiltInLibrary.files shouldContainExactly realFiles()
        val lib = ScenarioLibraryLoader(parser()).load { BuiltInLibrary.files }
        lib.loadErrors.shouldBeEmpty()
        lib.scenarios.map { it.id.value } shouldContainExactly IDS
    }

    "test language xx from fixtures becomes available without code changes (19.6)" {
        val xx = LangFile("xx.json", checkNotNull(javaClass.getResource("/fixtures/lang/xx.json")).readText(Charsets.UTF_8))
        val real = projectLangSource()
        val result = LanguagePackLoader.loadAll(LangFileSource { real.files() + xx })
        result.errors.shouldBeEmpty()
        val pack = result.packs.getValue(Language("xx"))
        BaseModeTemplates.REQUIRED_KEYS.forEach { pack.templates.has(it) shouldBe true }
        val available = LanguageAvailability(result.packs) { true }.availableLanguages()
        available shouldContain Language("xx")
        available.toSet() shouldBe REQUIRED + Language("xx")
    }

    "every question of lang/test-legal-questions.{tag}.txt gets the lawyer redirect without legal guarantees (23.4)" {
        val packs = realPacks()
        val router = LegalRouter(packs)
        val filter = ResponseFilter(packs, HeuristicLanguageDetector(packs), allowedPhones = { emptySet() })
        val lines = mutableListOf<String>()
        var checked = 0
        for (language in REQUIRED) {
            val pack = packs.getValue(language)
            val redirect = pack.lists.lawyerRedirects.first()
            val guarantees = PhraseMatcher(pack.lists.forbidden.getValue(ForbiddenCategory.LEGAL_GUARANTEE))
            val questions = File(langDir, "test-legal-questions.${language.tag}.txt").readLines(Charsets.UTF_8)
                .map { it.trim() }.filter { it.isNotEmpty() }
            (questions.size >= 10) shouldBe true
            for (q in questions) for (form in AddressForm.entries) {
                checked++
                val kind = router.classify(q, language)
                if (kind == null) { lines += "$language $form not classified as legal: $q"; continue }
                val reply = router.reply(kind, DialogueContext(language, form, pack))
                val issues = buildList {
                    if (!reply.contains(redirect)) add("no lawyer redirect")
                    if (guarantees.containsAny(reply)) add("legal guarantee")
                    val r = filter.check(FilterInput(reply, TextType.ANSWER, language, fromLlm = false, requireAssumptionMarker = false))
                    if (r != FilterResult.Pass) add("filter $r")
                }
                if (issues.isNotEmpty()) lines += "$language $form $kind ${issues.joinToString("; ")}: $q -> $reply"
            }
        }
        report("Legal test questions vs lawyer redirect (23.4)", lines, checked)
        lines.shouldBeEmpty()
    }

    "parsing 500 generated scenario files takes less than 2 s (9.4)" {
        val library = Arb.library(500..500).sample(RandomSource.seeded(94L)).value
        val files = ScenarioPrinter().print(library)
        files shouldHaveSize 500
        val p = parser()
        p.parse(files.take(20)) // прогрев JIT
        val started = System.nanoTime()
        val result = p.parse(files)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("Parsed ${files.size} generated files in $elapsedMs ms")
        result.errors.shouldBeEmpty()
        result.scenarios shouldHaveSize 500
        (elapsedMs < 2_000) shouldBe true
    }
})
