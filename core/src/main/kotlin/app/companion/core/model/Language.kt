package app.companion.core.model

import kotlinx.serialization.Serializable

/** Язык интерфейса и общения по тегу BCP 47: "uk", "ru", "en" (19.1). */
@Serializable
@JvmInline
value class Language(val tag: String) {
    override fun toString(): String = tag

    companion object {
        val UK = Language("uk")
        val RU = Language("ru")
        val EN = Language("en")
    }
}
