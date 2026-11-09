package app.companion.core.model

import kotlinx.serialization.Serializable

/** Идентификатор Сценария, формат `^S\d{2,3}$` (проверяется ScenarioValidator). */
@Serializable
@JvmInline
value class ScenarioId(val value: String) {
    override fun toString(): String = value
}

/** Глобальный идентификатор Признака, например "drink_offer". */
@Serializable
@JvmInline
value class SignId(val value: String) {
    override fun toString(): String = value
}
