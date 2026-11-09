package app.companion.core.escalation

import app.companion.core.model.Level
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Сообщения настроек о контактах помощи (18.12, 18.13, конфликт 7). Тексты локализует UI. */
enum class ContactNotice {
    /** «Номер линии помощи не настроен» (18.13). */
    HELPLINE_NOT_CONFIGURED,

    /** «Номер экстренных служб не настроен» (конфликт 7). */
    EMERGENCY_NOT_CONFIGURED,

    /** Дата проверки номера старше 180 дней (18.12). */
    VERIFICATION_STALE,
}

/** Чистые правила эскалации: какие кнопки показать и какие предупреждения вывести в настройках. */
class EscalationPolicy(private val staleAfterDays: Long = STALE_AFTER_DAYS) {

    /**
     * Кнопки для Уровня (18.2–18.4). Показываются только роли с заданным номером (18.11, 18.13, конфликт 7).
     * Зелёный и жёлтый — без кнопок, оранжевый — только Куратор, красный — все заданные роли.
     */
    fun buttons(level: Level, contacts: HelpContacts): Set<ContactRole> {
        val roles = when (level) {
            Level.GREEN, Level.YELLOW -> emptyList()
            Level.ORANGE -> listOf(ContactRole.CURATOR)
            Level.RED -> ContactRole.entries
        }
        return roles.filterTo(linkedSetOf()) { contacts.isConfigured(it) }
    }

    /** true, если хотя бы один номер из конфигурации проверен более [staleAfterDays] дней назад (18.12). */
    fun staleWarning(contacts: HelpContacts, today: LocalDate): Boolean =
        listOfNotNull(contacts.helpline, contacts.emergency)
            .any { ChronoUnit.DAYS.between(it.verifiedAt, today) > staleAfterDays }

    /** Номер линии помощи для подстановки в S11; null — использовать вариант без номера (18.12, 18.13). */
    fun helplineForPrompt(contacts: HelpContacts): String? = contacts.numberFor(ContactRole.HELPLINE)

    /** Сообщения для экрана настроек. */
    fun notices(contacts: HelpContacts, today: LocalDate): Set<ContactNotice> = buildSet {
        if (!contacts.isConfigured(ContactRole.HELPLINE)) add(ContactNotice.HELPLINE_NOT_CONFIGURED)
        if (!contacts.isConfigured(ContactRole.EMERGENCY)) add(ContactNotice.EMERGENCY_NOT_CONFIGURED)
        if (staleWarning(contacts, today)) add(ContactNotice.VERIFICATION_STALE)
    }

    companion object {
        const val STALE_AFTER_DAYS = 180L
    }
}
