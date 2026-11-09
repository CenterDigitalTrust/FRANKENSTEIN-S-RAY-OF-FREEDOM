package app.companion.core.signs

import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.Language
import app.companion.core.model.SignId

/**
 * Ищет Признаки во фрагменте расшифровки речи по фразам из [SignDetectorConfig] (совпадение
 * последовательности токенов). Расшифровка не сохраняется: метод возвращает только Признаки (6.9, 6.12).
 */
class KeywordSignSource(config: SignDetectorConfig) {
    private val matchers: Map<Language, List<Pair<SignId, PhraseMatcher>>> = config.keywordSigns
        .flatMap { k -> k.phrases.map { (lang, phrases) -> Triple(lang, k.sign, phrases) } }
        .groupBy({ it.first }, { it.second to PhraseMatcher(it.third) })

    /** Признаки, найденные в [transcript] на языке [language]; текст не хранится и не логируется. */
    fun detect(transcript: String, language: Language): Set<SignId> =
        matchers[language].orEmpty()
            .filter { (_, matcher) -> matcher.containsAny(transcript) }
            .mapTo(sortedSetOf(compareBy { it.value })) { it.first }
}
