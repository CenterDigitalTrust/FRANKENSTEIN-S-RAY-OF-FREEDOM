package app.companion.core.model

import app.companion.core.lang.LanguagePack

/** Текущий язык, форма обращения и Языковые_списки для построения реплик агента. */
data class DialogueContext(val language: Language, val addressForm: AddressForm, val pack: LanguagePack)
