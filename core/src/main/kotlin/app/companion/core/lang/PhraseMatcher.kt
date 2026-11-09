package app.companion.core.lang

/**
 * Finds phrases in a text by contiguous token sequence (not by substring),
 * so «скрой» does not match inside «раскрой». Word forms are listed explicitly (17.2).
 */
class PhraseMatcher(phrases: Collection<String>) {
    private val entries: List<Pair<String, List<String>>> = phrases
        .distinct()
        .map { it to TextNormalizer.tokens(it) }
        .filter { it.second.isNotEmpty() }

    /** Phrases (as given) found in [text], in the order they were supplied, without duplicates. */
    fun findAll(text: String): List<String> {
        val tokens = TextNormalizer.tokens(text)
        return entries.filter { (_, phrase) -> containsSequence(tokens, phrase) }.map { it.first }
    }

    fun containsAny(text: String): Boolean {
        val tokens = TextNormalizer.tokens(text)
        return entries.any { (_, phrase) -> containsSequence(tokens, phrase) }
    }

    private fun containsSequence(tokens: List<String>, phrase: List<String>): Boolean {
        if (phrase.size > tokens.size) return false
        for (start in 0..tokens.size - phrase.size) {
            var ok = true
            for (i in phrase.indices) {
                if (tokens[start + i] != phrase[i]) { ok = false; break }
            }
            if (ok) return true
        }
        return false
    }
}
