package app.companion.content

import android.content.res.AssetManager
import app.companion.core.escalation.HelpContactsConfig
import app.companion.core.lang.LangFile
import app.companion.core.lang.LangFileSource
import app.companion.core.lang.LanguageAvailability
import app.companion.core.lang.LanguagePack
import app.companion.core.lang.LanguagePackLoader
import app.companion.core.model.Language
import app.companion.core.model.SignId
import app.companion.core.scenario.ScenarioFile
import app.companion.core.scenario.ScenarioLibrary
import app.companion.core.scenario.ScenarioLibraryLoader
import app.companion.core.scenario.ScenarioParser
import app.companion.core.signs.LoudnessConfig
import app.companion.core.signs.SignDetectorConfig
import java.io.IOException

/**
 * Файлы контента: языковые наборы (папка lang), Библиотека_сценариев (папка scenarios) и конфигурация
 * (папка config). Источник на устройстве — [AssetContentFiles]; в тестах — файлы из корня проекта.
 * Отсутствующая папка или файл дают пустой результат, а не исключение.
 */
interface ContentFiles {
    fun langFiles(): List<LangFile>
    fun scenarioFiles(): List<ScenarioFile>

    /** Содержимое файла конфигурации по имени (`sign-detectors.json`); null, если файла нет. */
    fun config(name: String): String?
}

/**
 * [ContentFiles] из assets APK: каталоги `lang`, `scenarios`, `config`.
 *
 * Задача Gradle `copyContentAssets` (`app/build.gradle.kts`) кладёт в assets JSON-файлы папок контента из
 * корня проекта (9.2, 19.6). Если assets недоступны или пусты, Библиотека_сценариев берётся из
 * `BuiltInLibrary` (9.10), языковых наборов нет, а приложение всё равно запускается.
 */
class AssetContentFiles(private val assets: AssetManager) : ContentFiles {
    override fun langFiles(): List<LangFile> = jsonFiles(LANG_DIR).map { (name, text) -> LangFile(name, text) }

    override fun scenarioFiles(): List<ScenarioFile> = jsonFiles(SCENARIOS_DIR).map { (name, text) -> ScenarioFile(name, text) }

    override fun config(name: String): String? = read("$CONFIG_DIR/$name")

    private fun jsonFiles(dir: String): List<Pair<String, String>> {
        val names = try {
            assets.list(dir).orEmpty()
        } catch (e: IOException) {
            emptyArray()
        }
        return names.filter { it.endsWith(".json") }.sorted().mapNotNull { name -> read("$dir/$name")?.let { name to it } }
    }

    private fun read(path: String): String? = try {
        assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }
    } catch (e: IOException) {
        null
    }

    private companion object {
        const val LANG_DIR = "lang"
        const val SCENARIOS_DIR = "scenarios"
        const val CONFIG_DIR = "config"
    }
}

/**
 * Загруженный контент процесса: языковые наборы, Библиотека_сценариев, конфигурация Признаков и
 * Конфигурация_контактов_помощи. Загружается один раз при запуске.
 */
class AppContent(
    val packs: Map<Language, LanguagePack>,
    val library: ScenarioLibrary,
    val signConfig: SignDetectorConfig,
    val helpContacts: HelpContactsConfig,
) {
    /** Языки с полным набором ресурсов (19.5): языковой набор, строки интерфейса и переводы Сценариев. */
    val availableLanguages: List<Language> = LanguageAvailability(packs) { language ->
        library.scenarios.all { language in it.name }
    }.availableLanguages()

    /** Набор языка; если его нет, набор английского или любой загруженный. */
    fun pack(language: Language): LanguagePack? = packs[language] ?: packs[Language.EN] ?: packs.values.firstOrNull()

    companion object {
        /** Языки, для которых в `:ui` и `:app` есть строки интерфейса (values, values-ru, values-uk). */
        val UI_LANGUAGES: Set<Language> = setOf(Language.UK, Language.RU, Language.EN)

        /** Порог громкости по умолчанию, если `sign-detectors.json` не прочитан (те же значения, что в config). */
        val DEFAULT_SIGN_CONFIG = SignDetectorConfig(
            keywordSigns = emptyList(),
            imageLabelSigns = emptyList(),
            loudness = LoudnessConfig(SignId("loud_voices"), thresholdDb = 8.0f, minDurationMs = 3_000),
        )

        /**
         * Загружает контент из [files]. Любой нечитаемый файл заменяется безопасным значением: нет языкового
         * набора, Библиотека_сценариев из `BuiltInLibrary` (9.10), Признаки без ключевых фраз и меток,
         * контакты помощи без номеров (кнопки линии помощи и экстренных служб не показываются, 18.13).
         */
        fun load(files: ContentFiles): AppContent {
            val packs = try {
                LanguagePackLoader.loadAll(LangFileSource { files.langFiles() }) { it in UI_LANGUAGES }.packs
            } catch (e: Exception) {
                emptyMap()
            }
            val parser = ScenarioParser(
                requiredLanguages = UI_LANGUAGES,
                languagePacks = packs,
                allowedSubstitutions = configOrNull(files, "substitutions.json") { ScenarioParser.substitutionKeys(it) }
                    ?: emptySet(),
                knownSources = configOrNull(files, "sources.json") { ScenarioParser.sourceIds(it) } ?: emptySet(),
            )
            val library = ScenarioLibraryLoader(parser).load { files.scenarioFiles() }
            val signs = configOrNull(files, "sign-detectors.json") { SignDetectorConfig.parse(it) } ?: DEFAULT_SIGN_CONFIG
            val help = configOrNull(files, "help-contacts.json") { HelpContactsConfig.parse(it) } ?: HelpContactsConfig()
            return AppContent(packs, library, signs, help)
        }

        private fun <T> configOrNull(files: ContentFiles, name: String, parse: (String) -> T): T? = try {
            files.config(name)?.let(parse)
        } catch (e: Exception) {
            null
        }
    }
}
