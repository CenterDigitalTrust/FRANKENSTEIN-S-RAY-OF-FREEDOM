package app.companion.core.escalation

import app.companion.core.model.Language

/**
 * Голосовое предложение связаться с Куратором для оранжевого Уровня (18.3).
 * Одно предложение, язык вероятности, без обращения на «ты»/«вы», поэтому подходит обеим формам.
 */
object CuratorOfferTexts {
    private val texts = mapOf(
        Language.UK to "Можливо, зараз допоможе розмова з куратором, кнопка дзвінка на екрані.",
        Language.RU to "Возможно, сейчас поможет разговор с куратором, кнопка звонка на экране.",
        Language.EN to "Talking to your curator might help right now, the call button is on the screen.",
    )

    fun forLanguage(language: Language): String = texts[language] ?: texts.getValue(Language.EN)
}
