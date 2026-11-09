package app.companion.core.filter

// PLACEHOLDER: минимальный тип, чтобы LanguagePack компилировался.
// Полное содержимое (резервные формулировки по типу текста и форме обращения) — в задаче про ResponseFilter/FallbackTexts.

/** Нейтральные_резервные_формулировки языка. */
data class FallbackTexts(val texts: Map<String, String> = emptyMap())
