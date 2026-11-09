package app.companion.core.scenario

/** Источник файлов `scenarios/` (папка проекта, assets APK, фикстуры тестов). Может бросить исключение при ошибке чтения. */
fun interface ScenarioFileSource {
    fun files(): List<ScenarioFile>
}

/**
 * Загружает Библиотеку_сценариев из [ScenarioFileSource] (9.4). Если файлы не читаются, их нет
 * или ни один Сценарий не загрузился, используется [BuiltInLibrary] и `usedBuiltIn = true` (9.10).
 * Ошибки основного источника сохраняются в `loadErrors`, чтобы их можно было показать.
 */
class ScenarioLibraryLoader(
    private val parser: ScenarioParser,
    private val builtIn: ScenarioFileSource = ScenarioFileSource { BuiltInLibrary.files },
) {
    fun load(source: ScenarioFileSource): ScenarioLibrary {
        val primary = try {
            parser.parse(source.files())
        } catch (e: Exception) {
            ParseResult(emptyList(), listOf(ScenarioError.Syntax(SOURCE_NAME, null, "unreadable: ${e.message ?: e::class.simpleName}")))
        }
        if (primary.scenarios.isNotEmpty()) return InMemoryScenarioLibrary.from(primary)
        val fallback = parser.parse(builtIn.files())
        return InMemoryScenarioLibrary(fallback.scenarios, primary.errors + fallback.errors, usedBuiltIn = true)
    }

    companion object {
        const val SOURCE_NAME = "scenarios/"
    }
}
