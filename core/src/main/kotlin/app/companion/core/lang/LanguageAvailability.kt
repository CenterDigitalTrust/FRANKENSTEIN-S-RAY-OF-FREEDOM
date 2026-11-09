package app.companion.core.lang

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.model.Language

/**
 * Какие языки можно предложить для выбора (19.5).
 * Набор [packs] содержит только успешно загруженные языки (все Языковые_списки на месте, см. [LanguagePackLoader]).
 * [libraryComplete] сообщает, заполнены ли все локализованные поля Библиотеки_сценариев для языка.
 */
class LanguageAvailability(
    private val packs: Map<Language, LanguagePack>,
    private val libraryComplete: (Language) -> Boolean,
) {
    fun availableLanguages(): List<Language> =
        packs.values.filter { isComplete(it) && libraryComplete(it.language) }.map { it.language }

    private fun isComplete(pack: LanguagePack): Boolean =
        pack.uiStringsComplete && BaseModeTemplates.REQUIRED_KEYS.all { pack.templates.has(it) }
}
