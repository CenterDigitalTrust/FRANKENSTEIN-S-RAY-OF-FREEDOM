package app.companion.content

import app.companion.core.escalation.HelpContacts
import app.companion.core.escalation.VerifiedNumber
import app.companion.core.lang.LangFile
import app.companion.core.model.Language
import app.companion.core.scenario.ScenarioFile
import app.companion.state.AppState
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import java.io.File
import java.time.LocalDate

/** Файлы контента из корня проекта: то же, что задача 27.5 положит в assets. */
private class ProjectFiles(private val root: File = File("..")) : ContentFiles {
    override fun langFiles(): List<LangFile> = json("lang").map { LangFile(it.name, it.readText(Charsets.UTF_8)) }
    override fun scenarioFiles(): List<ScenarioFile> = json("scenarios").map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) }
    override fun config(name: String): String? = File(root, "config/$name").takeIf { it.isFile }?.readText(Charsets.UTF_8)
    private fun json(dir: String): List<File> =
        File(root, dir).listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }.sortedBy { it.name }
}

/** Пустые assets: до задачи 27.5 контента в APK нет. */
private object NoFiles : ContentFiles {
    override fun langFiles(): List<LangFile> = emptyList()
    override fun scenarioFiles(): List<ScenarioFile> = emptyList()
    override fun config(name: String): String? = null
}

class AppContentTest : FunSpec({
    test("project content loads three languages and the scenario library from files (9.4, 19.5)") {
        val content = AppContent.load(ProjectFiles())
        content.availableLanguages.shouldContainExactlyInAnyOrder(Language.UK, Language.RU, Language.EN)
        content.library.usedBuiltIn shouldBe false
        content.library.scenarios.size shouldBe 14
        content.signConfig.keywordSigns.isNotEmpty() shouldBe true
    }

    test("without scenario files the built-in library is used (9.10)") {
        val project = ProjectFiles()
        val noScenarios = object : ContentFiles by project {
            override fun scenarioFiles(): List<ScenarioFile> = emptyList()
        }
        val content = AppContent.load(noScenarios)
        content.library.usedBuiltIn shouldBe true
        content.library.scenarios.size shouldBe 14
    }

    test("empty assets do not crash: no languages, default sign config, no help numbers") {
        val content = AppContent.load(NoFiles)
        content.packs.keys.shouldBeEmpty()
        content.availableLanguages.shouldBeEmpty()
        content.signConfig shouldBe AppContent.DEFAULT_SIGN_CONFIG
        content.helpContacts.toContacts(null, null) shouldBe HelpContacts.NONE
        content.pack(Language.UK) shouldBe null
    }

    test("allowed phones include help numbers and the user's contacts, normalized to digits") {
        val contacts = HelpContacts(
            curator = "+380 (44) 000-00-01",
            trustedPerson = "",
            helpline = VerifiedNumber("0 800 000 002", LocalDate.of(2026, 1, 1), "test"),
            emergency = null,
        )
        AppState.allowedPhones(contacts) shouldBe setOf("380440000001", "0800000002")
    }
})
