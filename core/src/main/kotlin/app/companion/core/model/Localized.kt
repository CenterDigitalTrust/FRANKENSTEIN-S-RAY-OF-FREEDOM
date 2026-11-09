package app.companion.core.model

/** Текст на нескольких языках. */
typealias Localized = Map<Language, String>

/** Статическая Подсказка в двух формах обращения. `formal` обязателен для uk и ru (проверяет ScenarioValidator). */
data class PromptVariants(val informal: String, val formal: String?) {
    /** Вариант для формы обращения; при отсутствии формального варианта — неформальный. */
    fun forForm(form: AddressForm): String = when (form) {
        AddressForm.INFORMAL -> informal
        AddressForm.FORMAL -> formal ?: informal
    }
}
