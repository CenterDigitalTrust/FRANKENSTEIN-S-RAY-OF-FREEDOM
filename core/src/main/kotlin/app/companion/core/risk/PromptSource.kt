package app.companion.core.risk

import kotlinx.serialization.Serializable

/** Источник текста дневной Подсказки (10.7): LLM или Статическая_подсказка. */
@Serializable
enum class TextSource { LLM, STATIC }
