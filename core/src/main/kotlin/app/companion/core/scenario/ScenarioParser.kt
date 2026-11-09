package app.companion.core.scenario

import app.companion.core.lang.LanguagePack
import app.companion.core.model.Language
import app.companion.core.model.Scenario
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

data class ParseResult(val scenarios: List<Scenario>, val errors: List<ScenarioError>)

/**
 * Разбирает JSON-файлы папки `scenarios` (9.4–9.9). Чистый Kotlin: на вход строки, на выход Сценарии и ошибки.
 * Некорректный файл пропускается, остальные загружаются.
 */
class ScenarioParser(
    requiredLanguages: Set<Language>,
    languagePacks: Map<Language, LanguagePack>,
    allowedSubstitutions: Set<String>,
    knownSources: Set<String>,
) {
    private val validator = ScenarioValidator(requiredLanguages, languagePacks, allowedSubstitutions, knownSources)

    /**
     * Файлы сортируются по имени лексикографически; при повторе id остаётся Сценарий из первого файла,
     * даже если тот файл не прошёл проверку (9.9). Файлы не с расширением `.json` пропускаются.
     * Результат отсортирован по id.
     */
    fun parse(files: List<ScenarioFile>): ParseResult {
        val scenarios = mutableListOf<Scenario>()
        val errors = mutableListOf<ScenarioError>()
        val firstFile = mutableMapOf<String, String>()
        for (file in files.filter { it.fileName.endsWith(".json") }.sortedBy { it.fileName }) {
            val root = try {
                Json.parseToJsonElement(file.content)
            } catch (e: SerializationException) {
                errors += ScenarioError.Syntax(file.fileName, null, e.message ?: "invalid JSON"); continue
            }
            if (root !is JsonObject) {
                errors += ScenarioError.Syntax(file.fileName, null, "root must be an object"); continue
            }
            val id = (root["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (id != null && ScenarioValidator.ID.matches(id)) {
                val first = firstFile[id]
                if (first != null) {
                    errors += ScenarioError.DuplicateId(file.fileName, id, listOf(first, file.fileName)); continue
                }
                firstFile[id] = file.fileName
            }
            val dto = try {
                JSON.decodeFromJsonElement<ScenarioDto>(root)
            } catch (e: SerializationException) {
                errors += ScenarioError.Syntax(file.fileName, id, e.message ?: "invalid structure"); continue
            } catch (e: IllegalArgumentException) {
                errors += ScenarioError.Syntax(file.fileName, id, e.message ?: "invalid structure"); continue
            }
            val result = validator.validate(file.fileName, dto)
            errors += result.errors
            result.scenario?.let { scenarios += it }
        }
        return ParseResult(scenarios.sortedBy { it.id.value }, errors)
    }

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Ключи из `config/substitutions.json`. */
        fun substitutionKeys(json: String): Set<String> = keys(json, "substitutions", "key")

        /** Идентификаторы из `config/sources.json`. */
        fun sourceIds(json: String): Set<String> = keys(json, "sources", "id")

        private fun keys(json: String, list: String, key: String): Set<String> {
            val root = Json.parseToJsonElement(json) as? JsonObject ?: return emptySet()
            return (root[list] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.get(key).stringOrNull() }
                .toSet()
        }

        private fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
