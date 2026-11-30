package app.companion.content

import app.companion.core.escalation.HelpContacts
import app.companion.core.lang.LangFile
import app.companion.core.model.Language
import app.companion.core.scenario.ScenarioFile
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * Каталог assets на диске с той же логикой, что у [AssetContentFiles]: список имён папки, только `.json`,
 * по имени. Подпапки и прочие файлы пропускаются.
 */
private class AssetsDirFiles(private val root: File) : ContentFiles {
    override fun langFiles(): List<LangFile> = json("lang").map { LangFile(it.name, it.readText(Charsets.UTF_8)) }
    override fun scenarioFiles(): List<ScenarioFile> = json("scenarios").map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) }
    override fun config(name: String): String? = File(root, "config/$name").takeIf { it.isFile }?.readText(Charsets.UTF_8)
    private fun json(dir: String): List<File> =
        File(root, dir).listFiles().orEmpty().filter { it.name.endsWith(".json") && it.isFile }.sortedBy { it.name }
}

/**
 * Объединённые assets отладочной сборки (результат `mergeDebugAssets`) содержат контент из корня проекта,
 * скопированный задачей `copyContentAssets` (9.2, 9.4, 19.6), и не содержат тестовых и посторонних файлов.
 * Путь передаёт `app/build.gradle.kts` через системное свойство `companion.mergedAssetsDir`.
 */
class ContentAssetsTest : FunSpec({
    val assets = File(
        requireNotNull(System.getProperty("companion.mergedAssetsDir")) {
            "companion.mergedAssetsDir is not set; run :app:testDebugUnitTest through Gradle"
        },
    )

    fun names(dir: String): List<String> = File(assets, dir).listFiles().orEmpty().map { it.name }

    test("assets contain the three language files and nothing else in lang") {
        names("lang").shouldContainExactlyInAnyOrder("uk.json", "ru.json", "en.json")
    }

    test("assets contain the 14 scenario files and no schema folder") {
        val scenarios = names("scenarios")
        scenarios.size shouldBe 14
        scenarios.all { Regex("S\\d{2,3}-.+\\.json").matches(it) } shouldBe true
        scenarios.map { it.substringBefore('-') }.toSet() shouldBe (1..14).map { "S%02d".format(it) }.toSet()
        File(assets, "scenarios/schema").exists() shouldBe false
    }

    test("assets contain the config files") {
        names("config").shouldContainExactlyInAnyOrder(
            "help-contacts.json",
            "sign-detectors.json",
            "sources.json",
            "substitutions.json",
        )
    }

    test("assets contain no test-only data, key files or other project-root files") {
        val ours = listOf("lang", "scenarios", "config").flatMap { dir ->
            File(assets, dir).walkTopDown().filter { it.isFile }.toList()
        }
        ours.filter { !it.name.endsWith(".json") }.shouldBeEmpty()
        val all = assets.walkTopDown().filter { it.isFile }.map { it.name }.toList()
        all.filter { it.startsWith("test-legal-questions") }.shouldBeEmpty()
        all.filter { it.endsWith(".env", ignoreCase = true) || it.startsWith(".env") }.shouldBeEmpty()
        all.filter { it.endsWith(".rar", ignoreCase = true) || it.endsWith(".mp4", ignoreCase = true) }.shouldBeEmpty()
    }

    test("content loaded from the assets has three languages, 14 scenarios and no help numbers (9.4, 9.10)") {
        val content = AppContent.load(AssetsDirFiles(assets))
        content.availableLanguages.shouldContainExactlyInAnyOrder(Language.UK, Language.RU, Language.EN)
        content.library.usedBuiltIn shouldBe false
        content.library.loadErrors.shouldBeEmpty()
        content.library.scenarios.size shouldBe 14
        content.signConfig.keywordSigns.isNotEmpty() shouldBe true
        // config/help-contacts.json поставляется без номеров (18.13).
        content.helpContacts.toContacts(null, null) shouldBe HelpContacts.NONE
    }
})
