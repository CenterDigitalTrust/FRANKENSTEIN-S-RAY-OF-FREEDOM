package app.companion.core.lang

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.filter.FallbackTexts
import app.companion.core.filter.FormVariants
import app.companion.core.filter.TextType
import app.companion.core.model.Language
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Файл языка: имя (`uk.json`) и содержимое. */
data class LangFile(val fileName: String, val content: String)

/** Источник файлов `lang/` (папка проекта, assets, фикстуры тестов). */
fun interface LangFileSource {
    fun files(): List<LangFile>
}

sealed interface LanguagePackError {
    val fileName: String

    data class Syntax(override val fileName: String, val message: String) : LanguagePackError
    data class MissingField(override val fileName: String, val field: String) : LanguagePackError
    data class InvalidField(override val fileName: String, val field: String, val detail: String) : LanguagePackError
    data class LanguageMismatch(override val fileName: String, val declared: String) : LanguagePackError
}

data class LanguagePackLoadResult(
    val packs: Map<Language, LanguagePack>,
    val errors: List<LanguagePackError>,
)

/**
 * Загружает [LanguagePack] из `lang/{tag}.json`. Тег языка берётся из имени файла (19.6):
 * новый язык добавляется новым файлом без изменения кода. Неизвестные ключи игнорируются.
 * Файл с отсутствующим или пустым списком не даёт набора, а даёт ошибки (19.5).
 */
object LanguagePackLoader {
    private val TAG = Regex("^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$")

    private val STRING_LISTS = listOf(
        "assumptionMarkers", "supports", "praise", "dangerSignals", "dismissCommands", "whyPhrases",
        "imperativeStarts", "lawyerRedirects", "supportPhrases", "stopwords",
    )

    /** Тег языка по имени файла или null, если файл не является файлом языка. */
    fun tagOf(fileName: String): String? {
        val name = fileName.substringAfterLast('/').substringAfterLast('\\')
        if (!name.endsWith(".json")) return null
        return name.removeSuffix(".json").takeIf { TAG.matches(it) }
    }

    fun loadAll(
        source: LangFileSource,
        uiStringsComplete: (Language) -> Boolean = { true },
    ): LanguagePackLoadResult {
        val packs = linkedMapOf<Language, LanguagePack>()
        val errors = mutableListOf<LanguagePackError>()
        source.files().sortedBy { it.fileName }.forEach { file ->
            val tag = tagOf(file.fileName) ?: return@forEach
            val language = Language(tag)
            parse(file.fileName, file.content, uiStringsComplete(language)).fold(
                onPack = { packs[language] = it },
                onErrors = { errors += it },
            )
        }
        return LanguagePackLoadResult(packs, errors)
    }

    sealed interface Parsed {
        data class Ok(val pack: LanguagePack) : Parsed
        data class Failed(val errors: List<LanguagePackError>) : Parsed

        fun fold(onPack: (LanguagePack) -> Unit, onErrors: (List<LanguagePackError>) -> Unit) = when (this) {
            is Ok -> onPack(pack)
            is Failed -> onErrors(errors)
        }
    }

    fun parse(fileName: String, content: String, uiStringsComplete: Boolean = true): Parsed {
        val tag = tagOf(fileName)
            ?: return Parsed.Failed(listOf(LanguagePackError.InvalidField(fileName, "fileName", "expected {tag}.json")))
        val root = try {
            Json.parseToJsonElement(content) as? JsonObject
                ?: return Parsed.Failed(listOf(LanguagePackError.Syntax(fileName, "root must be an object")))
        } catch (e: IllegalArgumentException) {
            return Parsed.Failed(listOf(LanguagePackError.Syntax(fileName, e.message ?: "invalid JSON")))
        }
        val r = Reader(fileName)
        (root["language"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let {
            if (it != tag) r.errors += LanguagePackError.LanguageMismatch(fileName, it)
        }
        val strings = STRING_LISTS.associateWith { r.stringList(root, it) }
        val forbidden = r.obj(root, "forbidden")?.let { obj ->
            ForbiddenCategory.entries.associateWith { r.stringList(obj, it.name, "forbidden.") }
        }
        val actions = r.objList(root, "actions") { o, path ->
            val lemma = r.string(o, "lemma", path)
            val forms = r.stringList(o, "forms", path)
            if (lemma != null && forms != null) ActionEntry(lemma, forms) else null
        }
        val legalTopics = r.objList(root, "legalTopics") { o, path ->
            val phrase = r.string(o, "phrase", path)
            val kind = r.string(o, "kind", path)?.let { k ->
                LegalKind.entries.firstOrNull { it.name == k }
                    ?: null.also { r.errors += LanguagePackError.InvalidField(fileName, "${path}kind", "unknown kind $k") }
            }
            if (phrase != null && kind != null) LegalTopic(phrase, kind) else null
        }
        val fallbacks = r.obj(root, "fallbacks")?.let { obj ->
            TextType.entries.associateWith { r.variants(obj, it.name, "fallbacks.") }
        }
        val templates = r.obj(root, "templates")?.let { obj ->
            val keys = (BaseModeTemplates.REQUIRED_KEYS + obj.keys).distinct()
            keys.associateWith { r.variants(obj, it, "templates.") }
        }
        if (r.errors.isNotEmpty()) return Parsed.Failed(r.errors.toList())

        val lists = LanguageLists(
            assumptionMarkers = strings.getValue("assumptionMarkers")!!,
            forbidden = forbidden!!.mapValues { it.value!! },
            actions = actions!!,
            supports = strings.getValue("supports")!!,
            praise = strings.getValue("praise")!!,
            dangerSignals = strings.getValue("dangerSignals")!!,
            legalTopics = legalTopics!!,
            dismissCommands = strings.getValue("dismissCommands")!!,
            whyPhrases = strings.getValue("whyPhrases")!!,
            imperativeStarts = strings.getValue("imperativeStarts")!!,
            lawyerRedirects = strings.getValue("lawyerRedirects")!!,
            supportPhrases = strings.getValue("supportPhrases")!!,
            stopwords = strings.getValue("stopwords")!!.map { TextNormalizer.normalize(it) }.toSet(),
        )
        return Parsed.Ok(
            LanguagePack(
                language = Language(tag),
                lists = lists,
                fallbacks = FallbackTexts(fallbacks!!.mapValues { it.value!! }),
                templates = BaseModeTemplates(templates!!.mapValues { it.value!! }),
                uiStringsComplete = uiStringsComplete,
            ),
        )
    }

    private class Reader(val fileName: String) {
        val errors = mutableListOf<LanguagePackError>()

        private fun missing(field: String): Nothing? = null.also { errors += LanguagePackError.MissingField(fileName, field) }
        private fun invalid(field: String, detail: String): Nothing? =
            null.also { errors += LanguagePackError.InvalidField(fileName, field, detail) }

        fun obj(o: JsonObject, key: String, path: String = ""): JsonObject? = when (val v = o[key]) {
            null -> missing(path + key)
            is JsonObject -> v
            else -> invalid(path + key, "expected object")
        }

        fun string(o: JsonObject, key: String, path: String = ""): String? = when (val v = o[key]) {
            null -> missing(path + key)
            else -> v.nonBlankString() ?: invalid(path + key, "expected non-empty string")
        }

        fun stringList(o: JsonObject, key: String, path: String = ""): List<String>? {
            val arr = array(o, key, path) ?: return null
            val items = arr.map { it.nonBlankString() }
            if (items.any { it == null }) return invalid(path + key, "expected non-empty strings")
            return items.filterNotNull()
        }

        fun <T> objList(o: JsonObject, key: String, item: (JsonObject, String) -> T?): List<T>? {
            val arr = array(o, key, "") ?: return null
            val before = errors.size
            val items = arr.mapIndexed { i, el ->
                val path = "$key[$i]."
                (el as? JsonObject)?.let { item(it, path) } ?: run {
                    if (el !is JsonObject) invalid("$key[$i]", "expected object")
                    null
                }
            }
            return if (errors.size == before) items.filterNotNull() else null
        }

        fun variants(o: JsonObject, key: String, path: String): FormVariants? {
            val v = obj(o, key, path) ?: return null
            val informal = string(v, "informal", "$path$key.") ?: return null
            val formal = v["formal"]?.let { it.nonBlankString() ?: invalid("$path$key.formal", "expected non-empty string") }
            return FormVariants(informal, formal)
        }

        private fun array(o: JsonObject, key: String, path: String): JsonArray? = when (val v = o[key]) {
            null -> missing(path + key)
            is JsonArray -> if (v.isEmpty()) invalid(path + key, "list is empty") else v
            else -> invalid(path + key, "expected array")
        }

        private fun JsonElement.nonBlankString(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    }
}
