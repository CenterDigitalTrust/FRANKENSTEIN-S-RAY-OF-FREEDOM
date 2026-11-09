package app.companion.core.filter

/**
 * Finds phone-like sequences: at least 3 digits, optionally with a leading «+»
 * and separators «space - ( )» between digits. Returns digits only (normalized),
 * so «+38 (044) 123-45-67» → «380441234567».
 */
class PhoneNumberScanner {
    fun scan(text: String): List<String> =
        candidate.findAll(text)
            .map { m -> m.value.filter { it.isDigit() } }
            .filter { it.length >= MIN_DIGITS }
            .toList()

    companion object {
        const val MIN_DIGITS = 3
        private val candidate = Regex("""\+?\(?\d(?:[ \u00A0\-()]{0,2}\d)*""")

        fun normalize(phone: String): String = phone.filter { it.isDigit() }
    }
}
