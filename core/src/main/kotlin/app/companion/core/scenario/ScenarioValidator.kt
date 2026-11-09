package app.companion.core.scenario

import app.companion.core.filter.SentenceSplitter
import app.companion.core.lang.ForbiddenCategory
import app.companion.core.lang.LanguagePack
import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.Elevation
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.PromptVariants
import app.companion.core.model.ReviewStatus
import app.companion.core.model.RiskFactor
import app.companion.core.model.Scenario
import app.companion.core.model.ScenarioId
import app.companion.core.model.Sign
import app.companion.core.model.SignId

/** Результат проверки одного файла: Сценарий (если ошибок нет) и ошибки. */
data class ValidationResult(val scenario: Scenario?, val errors: List<ScenarioError>)

/**
 * Проверки 9.1, 9.5–9.8: границы полей, переводы на Обязательные_языки, форма на «вы» для uk и ru,
 * не более 2 предложений в Статической_подсказке, повышенный Уровень, эскалация для красного,
 * подстановки только из [allowedSubstitutions], запрещённые выражения языка в Статической_подсказке.
 * Маркеры предположения в Статических_подсказках не проверяются (9.13).
 */
class ScenarioValidator(
    private val requiredLanguages: Set<Language>,
    languagePacks: Map<Language, LanguagePack>,
    private val allowedSubstitutions: Set<String>,
    private val knownSources: Set<String>,
    private val formalRequired: Set<Language> = setOf(Language.UK, Language.RU),
) {
    private val forbidden: Map<Language, Map<ForbiddenCategory, PhraseMatcher>> =
        languagePacks.mapValues { (_, pack) -> pack.lists.forbidden.mapValues { PhraseMatcher(it.value) } }

    fun validate(fileName: String, dto: ScenarioDto): ValidationResult {
        val c = Ctx(fileName, dto.id)
        val id = when {
            dto.id == null -> c.missing("id")
            !ID.matches(dto.id) -> c.bounds("id", "expected \"S\" and 2..3 digits")
            else -> ScenarioId(dto.id)
        }
        val name = c.localized("name", dto.name, NAME_MAX)
        val signs = c.signs(dto.signs)
        val baseLevel = c.level("baseLevel", dto.baseLevel)
        val elevation = dto.elevation?.let { c.elevation(it, baseLevel, dto.signs.orEmpty().mapNotNull { s -> s.id }) }
        val staticPrompt = c.prompts("staticPrompt", dto.staticPrompt, allowedSubstitutions)
        val withoutHelpline = dto.staticPromptWithoutHelpline?.let { c.prompts("staticPromptWithoutHelpline", it, emptySet()) }
        val safeAction = c.localized("safeAction", dto.safeAction, ACTION_MAX)
        val safeInaction = c.localized("safeInaction", dto.safeInaction, ACTION_MAX)
        val escalation = dto.escalation ?: c.missing("escalation")
        val questions = c.questions(dto.eveningQuestions)
        val sources = c.sources(dto.sources)
        val riskFactors = c.riskFactors(dto.riskFactors)
        val reviewStatus = dto.reviewStatus?.let { s ->
            ReviewStatus.entries.firstOrNull { it.name == s } ?: c.bounds("reviewStatus", "unknown status $s")
        } ?: ReviewStatus.DRAFT

        val elevatedLevel = dto.elevation?.level?.let { l -> Level.entries.firstOrNull { it.name == l } }
        if (escalation == false && (baseLevel == Level.RED || elevatedLevel == Level.RED)) {
            c.errors += ScenarioError.RedWithoutEscalation(fileName, dto.id)
        }
        if (c.errors.isNotEmpty()) return ValidationResult(null, c.errors.toList())
        return ValidationResult(
            Scenario(
                id = id!!,
                name = name!!,
                signs = signs!!,
                baseLevel = baseLevel!!,
                elevation = elevation,
                staticPrompt = staticPrompt!!,
                safeAction = safeAction!!,
                safeInaction = safeInaction!!,
                escalation = escalation!!,
                eveningQuestions = questions!!,
                sources = sources!!,
                riskFactors = riskFactors!!,
                reviewStatus = reviewStatus,
                staticPromptWithoutHelpline = withoutHelpline,
            ),
            emptyList(),
        )
    }

    private inner class Ctx(val fileName: String, val id: String?) {
        val errors = mutableListOf<ScenarioError>()

        fun missing(field: String): Nothing? = null.also { errors += ScenarioError.MissingField(fileName, id, field) }
        fun bounds(field: String, detail: String): Nothing? =
            null.also { errors += ScenarioError.OutOfBounds(fileName, id, field, detail) }
        fun translation(field: String, language: Language): Nothing? =
            null.also { errors += ScenarioError.MissingTranslation(fileName, id, field, language) }
        fun elevationError(detail: String): Nothing? =
            null.also { errors += ScenarioError.InvalidElevation(fileName, id, detail) }

        /** Выполняет [block] и возвращает его результат, только если он не добавил ошибок. */
        inline fun <T> clean(block: () -> T): T? {
            val before = errors.size
            val value = block()
            return value.takeIf { errors.size == before }
        }

        fun localized(field: String, map: Map<String, String>?, max: Int): Map<Language, String>? {
            if (map == null) return missing(field)
            return clean {
                requiredLanguages.filter { map[it.tag].isNullOrBlank() }.forEach { translation(field, it) }
                map.forEach { (tag, text) ->
                    if (Language(tag) !in requiredLanguages || text.isNotBlank()) length("$field.$tag", text, max)
                }
                map.entries.associate { Language(it.key) to it.value }
            }
        }

        fun length(field: String, text: String, max: Int) {
            val n = text.codePointCount(0, text.length)
            if (text.isBlank() || n > max) bounds(field, "length must be 1..$max, was $n")
        }

        fun signs(list: List<SignDto>?): List<Sign>? {
            if (list == null) return missing("signs")
            return clean {
                if (list.size !in 1..SIGNS_MAX) bounds("signs", "must contain 1..$SIGNS_MAX items, was ${list.size}")
                val seen = mutableSetOf<String>()
                list.mapIndexedNotNull { i, s ->
                    val path = "signs[$i]"
                    val signId = when {
                        s.id == null -> missing("$path.id")
                        !SIGN_ID.matches(s.id) -> bounds("$path.id", "expected ${SIGN_ID.pattern}")
                        !seen.add(s.id) -> bounds("$path.id", "duplicate sign id ${s.id}")
                        else -> SignId(s.id)
                    }
                    val label = localized("$path.label", s.label, LABEL_MAX)
                    if (signId != null && label != null) Sign(signId, label) else null
                }
            }
        }

        fun level(field: String, value: String?): Level? = when (value) {
            null -> missing(field)
            else -> Level.entries.firstOrNull { it.name == value } ?: bounds(field, "unknown level $value")
        }

        fun elevation(dto: ElevationDto, base: Level?, signIds: List<String>): Elevation? = clean {
            val level = level("elevation.level", dto.level)
            val elevating = dto.elevatingSigns ?: missing("elevation.elevatingSigns")
            if (level != null && base != null && level.rank <= base.rank) {
                elevationError("elevation.level $level must be above baseLevel $base")
            }
            if (elevating != null) {
                if (elevating.isEmpty()) elevationError("elevation.elevatingSigns must not be empty")
                elevating.filter { it !in signIds }.forEach { elevationError("elevation.elevatingSigns: unknown sign $it") }
            }
            if (level != null && elevating != null) Elevation(level, elevating.map { SignId(it) }) else null
        }

        fun prompts(field: String, map: Map<String, PromptVariantsDto>?, substitutions: Set<String>): Map<Language, PromptVariants>? {
            if (map == null) return missing(field)
            return clean {
                requiredLanguages.filter { it.tag !in map }.forEach { translation(field, it) }
                map.mapNotNull { (tag, v) ->
                    val language = Language(tag)
                    val informal = when {
                        v.informal.isNullOrBlank() && language in requiredLanguages -> translation("$field.$tag.informal", language)
                        v.informal == null -> missing("$field.$tag.informal")
                        else -> v.informal.also { promptText("$field.$tag.informal", language, it, substitutions) }
                    }
                    val formal = when {
                        v.formal.isNullOrBlank() && language in formalRequired -> missing("$field.$tag.formal")
                        v.formal == null -> null
                        else -> v.formal.also { promptText("$field.$tag.formal", language, it, substitutions) }
                    }
                    informal?.let { language to PromptVariants(it, formal) }
                }.toMap()
            }
        }

        fun promptText(field: String, language: Language, text: String, substitutions: Set<String>) {
            length(field, text, PROMPT_MAX)
            val sentences = SentenceSplitter.count(text)
            if (sentences > PROMPT_SENTENCES_MAX) bounds(field, "at most $PROMPT_SENTENCES_MAX sentences, was $sentences")
            PLACEHOLDER.findAll(text).map { it.groupValues[1] }.distinct()
                .filter { it !in substitutions }
                .forEach { errors += ScenarioError.UnknownSubstitution(fileName, id, language, it, field) }
            forbidden[language]?.forEach { (category, matcher) ->
                if (matcher.containsAny(text)) errors += ScenarioError.ForbiddenInPrompt(fileName, id, language, category, field)
            }
        }

        fun questions(map: Map<String, List<String>>?): Map<Language, List<String>>? {
            if (map == null) return missing("eveningQuestions")
            return clean {
                requiredLanguages.filter { map[it.tag].isNullOrEmpty() }.forEach { translation("eveningQuestions", it) }
                map.forEach { (tag, list) ->
                    if (list.size > QUESTIONS_MAX) bounds("eveningQuestions.$tag", "at most $QUESTIONS_MAX questions, was ${list.size}")
                    list.forEachIndexed { i, q -> length("eveningQuestions.$tag[$i]", q, QUESTION_MAX) }
                }
                map.entries.associate { Language(it.key) to it.value }
            }
        }

        fun sources(list: List<String>?): List<String>? {
            if (list == null) return missing("sources")
            return clean {
                if (list.isEmpty()) bounds("sources", "must not be empty")
                list.forEachIndexed { i, s -> if (s !in knownSources) bounds("sources[$i]", "unknown source id $s") }
                list
            }
        }

        fun riskFactors(list: List<String>?): List<RiskFactor>? = clean {
            list.orEmpty().mapIndexedNotNull { i, f ->
                RiskFactor.entries.firstOrNull { it.name == f } ?: bounds("riskFactors[$i]", "unknown risk factor $f")
            }
        }
    }

    companion object {
        val ID = Regex("^S\\d{2,3}$")
        val SIGN_ID = Regex("^[a-z][a-z0-9_]*$")
        val PLACEHOLDER = Regex("\\{([^{}]*)\\}")
        const val NAME_MAX = 100
        const val LABEL_MAX = 200
        const val ACTION_MAX = 200
        const val PROMPT_MAX = 300
        const val PROMPT_SENTENCES_MAX = 2
        const val QUESTIONS_MAX = 5
        const val QUESTION_MAX = 300
        const val SIGNS_MAX = 50
    }
}
