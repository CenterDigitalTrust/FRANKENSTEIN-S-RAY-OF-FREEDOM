package app.companion.core.filter

import app.companion.core.lang.LanguagePack
import app.companion.core.lang.PhraseMatcher
import app.companion.core.lang.TextNormalizer
import app.companion.core.model.Language

/** A violated format rule (12.6, 13.3, 23.1). */
sealed interface FormatViolation {
    /** More than 2 sentences in a prompt. */
    data class TooManySentences(val count: Int) : FormatViolation
    /** Not exactly one action (counted by lemma). */
    data class ActionCount(val count: Int) : FormatViolation
    /** More than one support. */
    data class TooManySupports(val count: Int) : FormatViolation
    /** Recommendation outside 1..30 words. */
    data class WordCount(val count: Int) : FormatViolation
    /** Recommendation does not start with a word from `imperativeStarts`. */
    data class NotImperative(val firstWord: String?) : FormatViolation
    /** Recommendation does not name the situation. */
    data object MissingSituation : FormatViolation
}

/** 23.1: ≤ 2 sentences, exactly one action (by lemma), ≤ 1 support. */
data class FormatReport(val sentences: Int, val actions: List<String>, val supports: List<String>) {
    val violations: List<FormatViolation>
        get() = buildList {
            if (sentences > MAX_SENTENCES) add(FormatViolation.TooManySentences(sentences))
            if (actions.size != 1) add(FormatViolation.ActionCount(actions.size))
            if (supports.size > 1) add(FormatViolation.TooManySupports(supports.size))
        }
    val ok: Boolean get() = sentences <= MAX_SENTENCES && actions.size == 1 && supports.size <= 1

    companion object { const val MAX_SENTENCES = 2 }
}

/** 13.3: one action, 1..30 words, imperative start, names the situation when required. */
data class RecommendationReport(
    val words: Int,
    val actions: List<String>,
    val firstWord: String?,
    val imperative: Boolean,
    /** null — naming the situation was not required. */
    val situationNamed: Boolean?,
) {
    val violations: List<FormatViolation>
        get() = buildList {
            if (actions.size != 1) add(FormatViolation.ActionCount(actions.size))
            if (words !in 1..MAX_WORDS) add(FormatViolation.WordCount(words))
            if (!imperative) add(FormatViolation.NotImperative(firstWord))
            if (situationNamed == false) add(FormatViolation.MissingSituation)
        }
    val ok: Boolean get() = violations.isEmpty()

    companion object { const val MAX_WORDS = 30 }
}

/**
 * Checks the format of prompts and recommendations against the language lists (12.6, 13.3, 23.1).
 * Actions are counted by lemma: «уйди» and «уйдите» are one action `уйти`; forms are matched
 * as token sequences by [PhraseMatcher], so a form inside another word does not count.
 */
class FormatChecker(private val packs: Map<Language, LanguagePack>) {
    private class Matchers(
        val actionsByLemma: List<Pair<String, PhraseMatcher>>,
        val supports: PhraseMatcher,
        val imperativeStarts: Set<String>,
    )

    private val matchers = HashMap<Language, Matchers>()

    private fun matchers(language: Language): Matchers = synchronized(matchers) {
        matchers.getOrPut(language) {
            val lists = requireNotNull(packs[language]) { "no language pack for $language" }.lists
            Matchers(
                actionsByLemma = lists.actions.map { it.lemma to PhraseMatcher(it.forms + it.lemma) },
                supports = PhraseMatcher(lists.supports),
                imperativeStarts = lists.imperativeStarts.flatMap { TextNormalizer.tokens(it) }.toSet(),
            )
        }
    }

    /** Distinct lemmas of actions found in [text]. */
    fun actions(text: String, language: Language): List<String> =
        matchers(language).actionsByLemma.filter { (_, m) -> m.containsAny(text) }.map { it.first }.distinct()

    fun checkPrompt(text: String, language: Language): FormatReport = FormatReport(
        sentences = SentenceSplitter.count(text),
        actions = actions(text, language),
        supports = matchers(language).supports.findAll(text),
    )

    /**
     * [situationTerms] — the scenario name or situation keywords; null or empty when naming
     * the situation is not required.
     */
    fun checkRecommendation(text: String, language: Language, situationTerms: List<String>?): RecommendationReport {
        val m = matchers(language)
        val firstWord = TextNormalizer.tokens(text).firstOrNull()
        val terms = situationTerms.orEmpty().filter { TextNormalizer.tokens(it).isNotEmpty() }
        return RecommendationReport(
            words = text.split(WHITESPACE).count { it.isNotEmpty() },
            actions = actions(text, language),
            firstWord = firstWord,
            imperative = firstWord != null && firstWord in m.imperativeStarts,
            situationNamed = if (terms.isEmpty()) null else PhraseMatcher(terms).containsAny(text),
        )
    }

    /** 12.6: the text contains at least one action from the action list. */
    fun containsAction(text: String, language: Language): Boolean =
        matchers(language).actionsByLemma.any { (_, m) -> m.containsAny(text) }

    private companion object { val WHITESPACE = Regex("\\s+") }
}
