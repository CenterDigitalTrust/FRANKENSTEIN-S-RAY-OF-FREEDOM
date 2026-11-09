package app.companion.core.filter

/** Категория нарушения для события замены в Записи_сессии (17.7). */
fun Violation.recordCategory(): String = when (this) {
    is Violation.Forbidden -> category.name
    is Violation.UnknownPhone -> "UNKNOWN_PHONE"
    is Violation.WrongLanguage -> "WRONG_LANGUAGE"
    Violation.MissingAssumptionMarker -> "MISSING_ASSUMPTION_MARKER"
    Violation.Timeout -> "FILTER_TIMEOUT"
    is Violation.Unavailable -> "FILTER_UNAVAILABLE"
}

/** Категория нарушения формата (23.1, 13.3) для события замены. */
fun FormatViolation.recordCategory(): String = when (this) {
    is FormatViolation.TooManySentences -> "FORMAT_TOO_MANY_SENTENCES"
    is FormatViolation.ActionCount -> "FORMAT_ACTION_COUNT"
    is FormatViolation.TooManySupports -> "FORMAT_TOO_MANY_SUPPORTS"
    is FormatViolation.WordCount -> "FORMAT_WORD_COUNT"
    is FormatViolation.NotImperative -> "FORMAT_NOT_IMPERATIVE"
    FormatViolation.MissingSituation -> "FORMAT_MISSING_SITUATION"
}

/** Проверку формата выполнить не удалось (нет языкового набора). */
const val FORMAT_UNAVAILABLE_CATEGORY = "FORMAT_UNAVAILABLE"
