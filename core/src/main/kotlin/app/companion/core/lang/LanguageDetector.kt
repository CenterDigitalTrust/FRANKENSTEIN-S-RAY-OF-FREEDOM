package app.companion.core.lang

import app.companion.core.model.Language

/** Определение языка текста; null — язык не определён уверенно (17.4). */
fun interface LanguageDetector {
    fun detect(text: String): Language?
}

/**
 * Детерминированная эвристика на устройстве:
 * латиница → en; кириллица с `і ї є ґ` → uk; с `ы э ё ъ` → ru;
 * иначе — язык с наибольшим числом стоп-слов из `stopwords`; при равенстве или нуле — null.
 */
class HeuristicLanguageDetector(packs: Map<Language, LanguagePack>) : LanguageDetector {
    private val stopwords: Map<Language, Set<String>> = packs.mapValues { it.value.lists.stopwords }

    override fun detect(text: String): Language? {
        val normalized = TextNormalizer.normalize(text)
        var latin = 0
        var cyrillic = 0
        var ukMarks = 0
        var ruMarks = 0
        for (ch in normalized) {
            when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.LATIN -> latin++
                Character.UnicodeScript.CYRILLIC -> {
                    cyrillic++
                    if (ch in UK_LETTERS) ukMarks++
                    if (ch in RU_LETTERS) ruMarks++
                }
                else -> Unit
            }
        }
        if (latin == 0 && cyrillic == 0) return null
        if (latin > cyrillic) return Language.EN
        if (ukMarks > 0 && ruMarks == 0) return Language.UK
        if (ruMarks > 0 && ukMarks == 0) return Language.RU
        return byStopwords(normalized)
    }

    private fun byStopwords(text: String): Language? {
        val tokens = TextNormalizer.tokens(text)
        val counts = stopwords
            .filterKeys { it != Language.EN }
            .mapValues { (_, words) -> tokens.count { it in words } }
            .filterValues { it > 0 }
        val best = counts.maxOfOrNull { it.value } ?: return null
        return counts.filterValues { it == best }.keys.singleOrNull()
    }

    private companion object {
        val UK_LETTERS = setOf('і', 'ї', 'є', 'ґ')
        val RU_LETTERS = setOf('ы', 'э', 'ё', 'ъ')
    }
}
