package app.companion.core.filter

/**
 * Counts sentences (9.5, 23.1). A sentence ends with «.», «!», «?» or the end of text;
 * a run of terminators such as an ellipsis («...», «…», «?!») counts as one end.
 * Fragments without letters or digits are not sentences.
 */
object SentenceSplitter {
    private val terminators = Regex("[.!?…]+")

    fun split(text: String): List<String> =
        text.split(terminators)
            .map { it.trim() }
            .filter { part -> part.any { it.isLetterOrDigit() } }

    fun count(text: String): Int = split(text).size
}
