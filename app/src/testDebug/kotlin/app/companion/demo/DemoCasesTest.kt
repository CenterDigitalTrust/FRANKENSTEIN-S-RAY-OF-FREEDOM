package app.companion.demo

import app.companion.content.AppContent
import app.companion.content.ContentFiles
import app.companion.core.lang.LangFile
import app.companion.core.model.Level
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.scenario.ScenarioFile
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File

/** Контент из корня проекта: те же файлы, что `copyContentAssets` кладёт в assets. */
private class BundledFiles(private val root: File = File("..")) : ContentFiles {
    override fun langFiles(): List<LangFile> = json("lang").map { LangFile(it.name, it.readText(Charsets.UTF_8)) }
    override fun scenarioFiles(): List<ScenarioFile> = json("scenarios").map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) }
    override fun config(name: String): String? = File(root, "config/$name").takeIf { it.isFile }?.readText(Charsets.UTF_8)
    private fun json(dir: String): List<File> =
        File(root, dir).listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }.sortedBy { it.name }
}

class DemoCasesTest : FunSpec({
    val content = AppContent.load(BundledFiles())
    val matcher = ScenarioMatcher(content.library)

    test("bundled scenario library is used, not the built-in fallback") {
        content.library.usedBuiltIn shouldBe false
    }

    DemoCases.ALL.forEach { case ->
        test("demo ${case.key} selects ${case.scenarioId} at ${case.level} with all its signs (10.1)") {
            val match = matcher.select(case.signs).shouldNotBeNull()
            match.scenario.id shouldBe case.scenarioId
            match.level shouldBe case.level
            match.matchedSigns shouldBe case.signs
        }
    }

    test("demo cases cover every level, use distinct scenarios and keys") {
        DemoCases.ALL.map { it.level }.toSet().shouldContainExactlyInAnyOrder(Level.entries)
        DemoCases.ALL.map { it.scenarioId }.toSet().size shouldBe DemoCases.ALL.size
        DemoCases.ALL.map { it.key }.toSet().size shouldBe DemoCases.ALL.size
    }
})
