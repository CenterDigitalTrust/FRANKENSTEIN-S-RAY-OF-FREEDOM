package app.companion.core.model

import kotlinx.serialization.Serializable

/** Форма обращения по выбору Пользователя (11.4): INFORMAL — «ты», FORMAL — «вы». */
@Serializable
enum class AddressForm { INFORMAL, FORMAL }
