package app.companion.core.scenario

import app.companion.core.lang.realPacks
import app.companion.core.model.Language
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private val scenariosDir = File(System.getProperty("companion.scenariosDir") ?: "../scenarios")
private val configDir = File(System.getProperty("companion.configDir") ?: "../config")

private fun parser() = ScenarioParser(
    requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
    languagePacks = realPacks(),
    allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
    knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
)

private fun realScenarios() = parser().parse(
    scenariosDir.listFiles().orEmpty().filter { it.isFile }.map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) },
).also { it.errors.shouldBeEmpty() }.scenarios

class ScenarioPrinterTest : StringSpec({
    "printing the 14 real scenarios and parsing back gives equal scenarios" {
        val original = realScenarios()
        original shouldHaveSize 14
        val printed = ScenarioPrinter().print(original)
        printed.map { it.fileName } shouldBe original.map { "${it.id.value}.json" }
        val reparsed = parser().parse(printed)
        reparsed.errors.shouldBeEmpty()
        reparsed.scenarios shouldBe original
    }

    "optional fields: prompt without helpline kept when present, nulls omitted" {
        val byId = ScenarioPrinter().print(realScenarios()).associateBy { it.fileName }
        val s11 = byId.getValue("S11.json").content
        s11 shouldContain "\"staticPromptWithoutHelpline\""
        val s02 = byId.getValue("S02.json").content
        s02 shouldNotContain "staticPromptWithoutHelpline"
        s02 shouldNotContain "null"
        s02 shouldContain "\n  \"id\": \"S02\""
    }

    "key order is fixed" {
        val content = ScenarioPrinter().print(realScenarios().take(1)).single().content
        val keys = listOf("\"id\"", "\"name\"", "\"signs\"", "\"baseLevel\"", "\"staticPrompt\"", "\"safeAction\"",
            "\"safeInaction\"", "\"escalation\"", "\"eveningQuestions\"", "\"sources\"", "\"riskFactors\"", "\"reviewStatus\"")
        val positions = keys.map { content.indexOf("\n  $it") }
        positions.forEach { (it >= 0) shouldBe true }
        positions shouldBe positions.sorted()
    }
})
