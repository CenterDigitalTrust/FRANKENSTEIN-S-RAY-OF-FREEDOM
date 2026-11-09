package app.companion.core.escalation

import kotlinx.serialization.Serializable

/** Роль контакта помощи (18.1). Номера телефонов в Записи_сессии не хранятся, только роль (18.10). */
@Serializable
enum class ContactRole { CURATOR, TRUSTED_PERSON, HELPLINE, EMERGENCY }

/** Статус автоматического уведомления Куратора (18.10). */
@Serializable
enum class CuratorNotifyStatus { NOT_ENABLED, SENT, NOT_DELIVERED }
