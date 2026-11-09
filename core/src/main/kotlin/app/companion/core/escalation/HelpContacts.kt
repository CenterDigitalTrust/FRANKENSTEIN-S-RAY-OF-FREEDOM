package app.companion.core.escalation

import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Номер из Конфигурации_контактов_помощи с датой проверки и источником (18.12).
 * [toString] не раскрывает номер, чтобы он не попал в журналы.
 */
data class VerifiedNumber(val number: String, val verifiedAt: LocalDate, val source: String) {
    init {
        require(number.isNotBlank()) { "number must not be blank" }
    }

    override fun toString(): String = "VerifiedNumber(verifiedAt=$verifiedAt, source=$source)"
}

/**
 * Контакты помощи. Куратор и Доверенное_лицо задаются в настройках, линия помощи и экстренные службы
 * только из Конфигурации_контактов_помощи (18.12, конфликт 7). Пустая строка равна «не задан».
 */
data class HelpContacts(
    val curator: String?,
    val trustedPerson: String?,
    val helpline: VerifiedNumber?,
    val emergency: VerifiedNumber?,
) {
    /** Номер для роли или null, если контакт не задан. */
    fun numberFor(role: ContactRole): String? = when (role) {
        ContactRole.CURATOR -> curator?.takeIf { it.isNotBlank() }
        ContactRole.TRUSTED_PERSON -> trustedPerson?.takeIf { it.isNotBlank() }
        ContactRole.HELPLINE -> helpline?.number
        ContactRole.EMERGENCY -> emergency?.number
    }

    fun isConfigured(role: ContactRole): Boolean = numberFor(role) != null

    override fun toString(): String =
        "HelpContacts(configured=${ContactRole.entries.filter { isConfigured(it) }})"

    companion object {
        val NONE = HelpContacts(null, null, null, null)
    }
}

/** Содержимое `config/help-contacts.json`: `{ "helpline": null | {...}, "emergency": null | {...} }`. */
@Serializable
data class HelpContactsConfig(
    val helpline: VerifiedNumberDto? = null,
    val emergency: VerifiedNumberDto? = null,
) {
    @Serializable
    data class VerifiedNumberDto(val number: String, val verifiedAt: String, val source: String) {
        fun toModel(): VerifiedNumber = VerifiedNumber(number, LocalDate.parse(verifiedAt), source)

        override fun toString(): String = "VerifiedNumberDto(verifiedAt=$verifiedAt, source=$source)"
    }

    /** Контакты помощи из конфигурации и настроек Пользователя. */
    fun toContacts(curator: String?, trustedPerson: String?): HelpContacts =
        HelpContacts(curator, trustedPerson, helpline?.toModel(), emergency?.toModel())

    companion object {
        private val json = Json { ignoreUnknownKeys = false }

        fun parse(text: String): HelpContactsConfig = json.decodeFromString(serializer(), text)
    }
}
