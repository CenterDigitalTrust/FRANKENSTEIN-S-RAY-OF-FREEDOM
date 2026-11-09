package app.companion.core.lang

import java.text.Normalizer
import java.util.Locale

/**
 * Tokenizer used for all phrase matching (17.2, 17.3).
 *
 * NFC, lowercase by [Locale.ROOT], apostrophes `’ ʼ '` → `'`, hyphens are kept inside words,
 * any other punctuation or symbol becomes a separator.
 */
object TextNormalizer {
    private const val APOSTROPHE = '\''
    private const val HYPHEN = '-'

    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT)

    fun tokens(text: String): List<String> {
        val normalized = normalize(text)
        val sb = StringBuilder(normalized.length)
        for (ch in normalized) {
            sb.append(
                when {
                    ch == '’' || ch == 'ʼ' || ch == APOSTROPHE -> APOSTROPHE
                    ch == HYPHEN || ch == '‐' || ch == '‑' -> HYPHEN
                    Character.isLetterOrDigit(ch) || Character.getType(ch) == Character.NON_SPACING_MARK.toInt() ||
                        Character.getType(ch) == Character.COMBINING_SPACING_MARK.toInt() -> ch
                    else -> ' '
                },
            )
        }
        return sb.split(' ')
            .map { it.trim(APOSTROPHE, HYPHEN) }
            .filter { it.isNotEmpty() }
    }
}
