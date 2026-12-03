package app.companion.ui.privacy

import androidx.annotation.StringRes
import app.companion.ui.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Политика_конфиденциальности (Требование 25): текст в `privacy_policy.xml` папок `values`, `values-ru`, `values-uk`, версия и дата здесь.
 * Версия и дата — константы, а не переводимые строки, поэтому на всех языках они одинаковые (25.15).
 * Версия входит в `ConsentText.VERSION`: новая Версия_политики снова показывает экран согласия (25.17, 25.18).
 */
object PrivacyPolicy {
    /** Менять VERSION и DATE при любой правке privacy_policy.xml на любом языке (25.17, 25.18). */
    const val VERSION: String = "1.1"

    /** ISO-дата редакции текста (черновик для хакатона, Д13). */
    const val DATE: String = "2026-12-03"

    /** Дата редакции как [LocalDate]. */
    val date: LocalDate get() = LocalDate.parse(DATE)

    /** Дата редакции в длинном формате языка интерфейса, например «1 декабря 2026 г.» (25.5, 25.16). */
    fun formattedDate(locale: Locale): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(date)

    /** Разделы в порядке показа; набор и порядок одинаковы на всех языках (25.15). */
    enum class Section(@param:StringRes val title: Int, @param:StringRes val body: Int) {
        /** Ответственный за обработку данных (25.6). */
        RESPONSIBLE(R.string.privacy_responsible_title, R.string.privacy_responsible_body),

        /** Обработка на устройстве (25.7). */
        ON_DEVICE(R.string.privacy_on_device_title, R.string.privacy_on_device_body),

        /** Что хранится на устройстве и как (25.8). */
        STORED(R.string.privacy_stored_title, R.string.privacy_stored_body),

        /** Когда данные покидают устройство (25.9). */
        LEAVES_DEVICE(R.string.privacy_leaves_title, R.string.privacy_leaves_body),

        /** Чего приложение не делает (25.10). */
        NOT_DONE(R.string.privacy_not_done_title, R.string.privacy_not_done_body),

        /** Сроки хранения и удаление (25.11). */
        RETENTION(R.string.privacy_retention_title, R.string.privacy_retention_body),

        /** Отзыв согласия и его последствия (25.12). */
        WITHDRAWAL(R.string.privacy_withdrawal_title, R.string.privacy_withdrawal_body),

        /** Права Пользователя и обращение (25.13). */
        RIGHTS(R.string.privacy_rights_title, R.string.privacy_rights_body),

        /** ИИ-агент не юрист (25.14). */
        NOT_A_LAWYER(R.string.privacy_not_lawyer_title, R.string.privacy_not_lawyer_body),

        /** Версия, дата и повторный показ экрана согласия при новой версии (25.5, 25.18). */
        VERSION_CHANGES(R.string.privacy_version_changes_title, R.string.privacy_version_changes_body),
    }
}
