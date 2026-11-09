package app.companion.core.signs

import app.companion.core.lang.LanguagePack
import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.Language
import app.companion.core.model.SignId

/**
 * Ищет выражения из Списка_сигналов_опасности (`LanguagePack.lists.dangerSignals`) в дневной речи,
 * реплике Пользователя или описании ситуации (18.7). [extraPhrases] дополняет списки языков
 * (например, фразами Признака `danger_signal` из `config/sign-detectors.json`). Текст не хранится.
 */
class DangerSignalDetector(
    packs: Map<Language, LanguagePack>,
    extraPhrases: Map<Language, List<String>> = emptyMap(),
) {
    private val matchers: Map<Language, PhraseMatcher> = (packs.keys + extraPhrases.keys).associateWith { lang ->
        PhraseMatcher(packs[lang]?.lists?.dangerSignals.orEmpty() + extraPhrases[lang].orEmpty())
    }

    /**
     * true, если в [text] есть сигнал опасности на языке [language]. Если для языка нет списка,
     * проверяются все известные языки: пропустить сигнал опаснее, чем лишний раз передать его куратору.
     */
    fun isDanger(text: String, language: Language): Boolean {
        val matcher = matchers[language] ?: return matchers.values.any { it.containsAny(text) }
        return matcher.containsAny(text)
    }

    /** Сигнал опасности добавляет Признак `danger_signal`, по которому выбирается S11 (18.7). */
    fun detect(text: String, language: Language): Set<SignId> =
        if (isDanger(text, language)) setOf(DANGER_SIGNAL) else emptySet()

    companion object {
        val DANGER_SIGNAL = SignId("danger_signal")

        /** Списки языковых наборов плюс фразы Признака `danger_signal` из настроек детекторов. */
        fun from(packs: Map<Language, LanguagePack>, config: SignDetectorConfig): DangerSignalDetector {
            val languages = config.keywordSigns.filter { it.sign == DANGER_SIGNAL }.flatMap { it.phrases.keys }.toSet()
            return DangerSignalDetector(packs, languages.associateWith { config.phrasesOf(DANGER_SIGNAL, it) })
        }
    }
}
