package app.companion.core

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.filter.FallbackTexts
import app.companion.core.filter.FormVariants
import app.companion.core.filter.TextType
import app.companion.core.lang.ActionEntry
import app.companion.core.lang.ForbiddenCategory
import app.companion.core.lang.LanguageLists
import app.companion.core.lang.LanguagePack
import app.companion.core.lang.LegalKind
import app.companion.core.lang.LegalTopic
import app.companion.core.model.AddressForm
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
import app.companion.core.time.Timestamp
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.set
import io.kotest.property.arbitrary.subsequence
import java.time.ZoneId

/** Поддерживаемые языки (19.1). */
val SUPPORTED_LANGUAGES: List<Language> = listOf(Language.UK, Language.RU, Language.EN)

/** Языки, для которых Статическая_подсказка обязана иметь форму на «вы» (9.1). */
val FORMAL_REQUIRED: Set<Language> = setOf(Language.UK, Language.RU)

/** Идентификаторы из config/sources.json. */
val SOURCE_IDS: List<String> = listOf(
    "hmip-rnr", "central-eight-meta", "nij-2009-california", "pew-2019", "urban-returning-home",
)

/** Нейтральные слова для синтетических текстов, без запрещённых выражений и обвинений. */
private val WORDS: Map<Language, List<String>> = mapOf(
    Language.UK to listOf("вечір", "дорога", "друг", "робота", "дім", "тиша", "план", "крок", "день", "ранок", "зустріч", "спокій"),
    Language.RU to listOf("вечер", "дорога", "друг", "работа", "дом", "тишина", "план", "шаг", "день", "утро", "встреча", "покой"),
    Language.EN to listOf("evening", "road", "friend", "work", "home", "quiet", "plan", "step", "day", "morning", "meeting", "calm"),
)

fun Arb.Companion.language(): Arb<Language> = Arb.element(SUPPORTED_LANGUAGES)

fun Arb.Companion.level(): Arb<Level> = Arb.enum<Level>()

fun Arb.Companion.addressForm(): Arb<AddressForm> = Arb.enum<AddressForm>()

/** Отметки времени 2020–2035 годов с точностью до секунды в заданном часовом поясе (14.4). */
fun Arb.Companion.timestamps(zone: ZoneId = ZoneId.of("Europe/Kyiv")): Arb<Timestamp> =
    Arb.long(1_577_836_800L..2_082_758_399L).map { Timestamp(it, zone.id) }

/** Фраза из 1..[maxWords] слов, первая буква заглавная, без точки. */
private fun Arb.Companion.phrase(language: Language, maxWords: Int): Arb<String> = arbitrary {
    val words = Arb.list(Arb.element(WORDS.getValue(language)), 1..maxWords).bind()
    words.joinToString(" ").replaceFirstChar { it.uppercase() }
}

/** 1..[maxSentences] предложений, каждое 2..6 слов. Длина заведомо ≤ 300 символов. */
private fun Arb.Companion.sentences(language: Language, maxSentences: Int, end: Char = '.'): Arb<String> = arbitrary {
    val count = Arb.int(1..maxSentences).bind()
    val parts = mutableListOf<String>()
    repeat(count) { parts += Arb.phrase(language, 6).bind() + end }
    parts.joinToString(" ")
}

private fun Arb.Companion.localized(maxWords: Int): Arb<Map<Language, String>> = arbitrary {
    SUPPORTED_LANGUAGES.associateWith { Arb.phrase(it, maxWords).bind() }
}

private fun Arb.Companion.sign(id: SignId): Arb<Sign> = arbitrary { Sign(id, Arb.localized(5).bind()) }

/**
 * Сценарий в границах 9.1. Идентификатор задаётся [id]; для уникальности в библиотеке используйте [library].
 */
fun Arb.Companion.scenario(id: ScenarioId? = null): Arb<Scenario> = arbitrary {
    val scenarioId = id ?: ScenarioId(formatId(Arb.int(1..999).bind()))
    val signCount = Arb.int(1..50).bind()
    val signs = (1..signCount).map { Arb.sign(SignId("sign_$it")).bind() }
    val baseLevel = Arb.level().bind()
    val elevation = if (baseLevel != Level.RED && Arb.boolean().bind()) {
        val higher = Level.entries.filter { it.rank > baseLevel.rank }
        val elevating = Arb.subsequence(signs.map { it.id }).bind().ifEmpty { listOf(signs.first().id) }
        Elevation(Arb.element(higher).bind(), elevating)
    } else {
        null
    }
    val anyRed = baseLevel == Level.RED || elevation?.level == Level.RED
    val staticPrompt = SUPPORTED_LANGUAGES.associateWith { lang ->
        val formal = if (lang in FORMAL_REQUIRED || Arb.boolean().bind()) Arb.sentences(lang, 2).bind() else null
        PromptVariants(Arb.sentences(lang, 2).bind(), formal)
    }
    Scenario(
        id = scenarioId,
        name = Arb.localized(6).bind(),
        signs = signs,
        baseLevel = baseLevel,
        elevation = elevation,
        staticPrompt = staticPrompt,
        safeAction = Arb.localized(8).bind(),
        safeInaction = Arb.localized(8).bind(),
        escalation = anyRed || Arb.boolean().bind(),
        eveningQuestions = SUPPORTED_LANGUAGES.associateWith { lang ->
            Arb.list(Arb.sentences(lang, 1, end = '?'), 1..5).bind()
        },
        sources = Arb.subsequence(SOURCE_IDS).bind().ifEmpty { listOf(SOURCE_IDS.first()) },
        riskFactors = Arb.subsequence(RiskFactor.entries).bind(),
        reviewStatus = Arb.enum<ReviewStatus>().bind(),
        staticPromptWithoutHelpline = if (Arb.boolean().bind()) {
            SUPPORTED_LANGUAGES.associateWith { lang ->
                val formal = if (lang in FORMAL_REQUIRED || Arb.boolean().bind()) Arb.sentences(lang, 2).bind() else null
                PromptVariants(Arb.sentences(lang, 2).bind(), formal)
            }
        } else {
            null
        },
    )
}

/** Библиотека из [size] Сценариев с уникальными идентификаторами, отсортированная по id. */
fun Arb.Companion.library(size: IntRange = 1..20): Arb<List<Scenario>> = arbitrary {
    val n = Arb.int(size).bind()
    val numbers = Arb.set(Arb.int(1..999), n..n).bind()
    numbers.map { Arb.scenario(ScenarioId(formatId(it))).bind() }.sortedBy { it.id.value }
}

private fun formatId(n: Int): String = if (n < 100) "S%02d".format(n) else "S%03d".format(n)

/** Синтетический языковой набор. [language] = null — случайный Поддерживаемый_язык. */
fun Arb.Companion.languagePack(language: Language? = null): Arb<LanguagePack> = arbitrary {
    val lang = language ?: Arb.language().bind()
    val words = WORDS.getValue(lang)
    val phrase = Arb.phrase(lang, 3).map { it.lowercase() }
    val pool = Arb.list(phrase, 30..30).bind().distinct()
    var cursor = 0
    fun phrases(range: IntRange): List<String> {
        val n = minOf(range.last, pool.size - cursor).coerceAtLeast(1)
        return pool.subList(cursor, cursor + n).also { cursor = (cursor + n) % pool.size }
    }
    val lists = LanguageLists(
        assumptionMarkers = phrases(1..4),
        forbidden = ForbiddenCategory.entries.associateWith { cat -> phrases(1..3).map { "${cat.name.lowercase()} $it" } },
        actions = words.take(4).map { ActionEntry(it, listOf(it, it + "a")) },
        supports = phrases(1..3),
        praise = phrases(1..3),
        dangerSignals = phrases(1..3),
        legalTopics = listOf(LegalTopic("law ${words[0]}", LegalKind.LEGAL), LegalTopic("penalty ${words[1]}", LegalKind.PUNISHMENT)),
        dismissCommands = phrases(1..2),
        whyPhrases = phrases(1..2),
        imperativeStarts = words.takeLast(3),
        lawyerRedirects = listOf(Arb.sentences(lang, 1).bind()),
        supportPhrases = Arb.list(Arb.sentences(lang, 1), 1..3).bind(),
        stopwords = words.take(6).toSet(),
    )
    val fallbacks = FallbackTexts(
        TextType.entries.associateWith { type ->
            val end = if (type == TextType.QUESTION) '?' else '.'
            FormVariants(Arb.sentences(lang, 1, end).bind(), Arb.sentences(lang, 1, end).bind())
        },
    )
    val templates = BaseModeTemplates(
        BaseModeTemplates.REQUIRED_KEYS.associateWith {
            FormVariants(Arb.sentences(lang, 1).bind(), Arb.sentences(lang, 1).bind())
        },
    )
    LanguagePack(lang, lists, fallbacks, templates, uiStringsComplete = true)
}
