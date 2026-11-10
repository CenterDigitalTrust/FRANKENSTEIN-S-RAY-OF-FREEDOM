package app.companion.core.evening

import app.companion.core.lang.TextNormalizer
import app.companion.core.model.Language

/**
 * Оценка дня этапа 1 (12.3): целое число от 1 до 5 цифрой или словом Выбранного_языка.
 * Регистр, пробелы по краям и одна конечная «.», «!» или «?» не важны; всё остальное — `null`.
 */
object RatingParser {
    private val DIGITS: Map<String, Int> = (1..5).associateBy { it.toString() }

    private val WORDS: Map<Language, Map<String, Int>> = mapOf(
        Language.UK to mapOf(
            "один" to 1, "одна" to 1, "одиниця" to 1, "два" to 2, "дві" to 2, "двійка" to 2,
            "три" to 3, "трійка" to 3, "чотири" to 4, "четвірка" to 4, "п'ять" to 5, "п'ятірка" to 5,
        ),
        Language.RU to mapOf(
            "один" to 1, "одна" to 1, "единица" to 1, "два" to 2, "две" to 2, "двойка" to 2,
            "три" to 3, "тройка" to 3, "четыре" to 4, "четвёрка" to 4, "четверка" to 4, "пять" to 5, "пятёрка" to 5,
            "пятерка" to 5,
        ),
        Language.EN to mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5),
    )

    fun parse(raw: String, language: Language): Int? {
        val s = TextNormalizer.normalize(raw)
            .replace('’', '\'').replace('ʼ', '\'')
            .trim()
            .removeSuffix(".").removeSuffix("!").removeSuffix("?")
            .trim()
        return DIGITS[s] ?: WORDS[language]?.get(s)
    }
}
