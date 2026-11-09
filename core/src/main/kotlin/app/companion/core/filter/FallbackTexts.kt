package app.companion.core.filter

import app.companion.core.model.AddressForm

/** Тип проверяемого текста (17.1). */
enum class TextType { PROMPT, QUESTION, ANSWER, RECOMMENDATION }

/** Текст в двух формах обращения; [formal] может отсутствовать, тогда используется [informal]. */
data class FormVariants(val informal: String, val formal: String? = null) {
    fun text(form: AddressForm): String = when (form) {
        AddressForm.INFORMAL -> informal
        AddressForm.FORMAL -> formal ?: informal
    }
}

/** Нейтральные_резервные_формулировки языка: по одной на каждый [TextType]. */
data class FallbackTexts(val texts: Map<TextType, FormVariants>) {
    init {
        val missing = TextType.entries.filter { it !in texts }
        require(missing.isEmpty()) { "Missing fallback texts: $missing" }
    }

    fun text(type: TextType, form: AddressForm): String = texts.getValue(type).text(form)
}
