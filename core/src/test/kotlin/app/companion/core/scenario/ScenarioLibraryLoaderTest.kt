package app.companion.core.scenario

import app.companion.core.lang.realPacks
import app.companion.core.model.Language
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.IOException

private val scenariosDir = File(System.getProperty("companion.scenariosDir") ?: "../scenarios")
private val configDir = File(System.getProperty("companion.configDir") ?: "../config")
private val IDS = (1..14).map { "S%02d".format(it) }

private fun dirSource() = ScenarioFileSource {
    scenariosDir.listFiles().orEmpty().filter { it.isFile }.map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) }
}

private fun loader() = ScenarioLibraryLoader(
    ScenarioParser(
        requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
        languagePacks = realPacks(),
        allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
        knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
    ),
)

class ScenarioLibraryLoaderTest : StringSpec({
    "BuiltInLibrary equals scenarios/ json files, sorted by name" {
        val expected = dirSource().files().filter { it.fileName.endsWith(".json") }.sortedBy { it.fileName }
        BuiltInLibrary.files shouldContainExactly expected
    }

    "BuiltInLibrary parses without errors into 14 scenarios" {
        val lib = loader().load { BuiltInLibrary.files }
        lib.loadErrors.shouldBeEmpty()
        lib.scenarios.map { it.id.value } shouldContainExactly IDS
    }

    "good files load from the source, built-in not used" {
        val lib = loader().load(dirSource())
        lib.usedBuiltIn shouldBe false
        lib.loadErrors.shouldBeEmpty()
        lib.scenarios.map { it.id.value } shouldContainExactly IDS
    }

    "empty source falls back to built-in" {
        val lib = loader().load { emptyList() }
        lib.usedBuiltIn shouldBe true
        lib.scenarios.map { it.id.value } shouldContainExactly IDS
    }

    "unreadable source falls back to built-in and reports the error" {
        val lib = loader().load { throw IOException("no assets") }
        lib.usedBuiltIn shouldBe true
        lib.scenarios.map { it.id.value } shouldContainExactly IDS
        lib.loadErrors.single().fileName shouldBe ScenarioLibraryLoader.SOURCE_NAME
    }

    "all files broken falls back to built-in, file errors kept" {
        val broken = dirSource().files().map { it.copy(content = "{ broken") }
        val lib = loader().load { broken }
        lib.usedBuiltIn shouldBe true
        lib.scenarios.map { it.id.value } shouldContainExactly IDS
        lib.loadErrors.shouldNotBeEmpty()
    }
})
