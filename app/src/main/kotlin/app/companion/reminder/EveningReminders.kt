package app.companion.reminder

import app.companion.core.model.Language
import app.companion.core.reminder.ReminderController
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderPolicy
import app.companion.core.reminder.ReminderSettings
import app.companion.sensors.session.SessionReminders
import app.companion.sensors.session.asSessionReminders
import app.companion.ui.settings.ReminderReplanner
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Время_вечернего_диалога и Выбранный_язык из настроек. */
data class ReminderPrefs(val time: LocalTime = ReminderPolicy.DEFAULT_TIME, val language: Language? = null)

/**
 * Последние прочитанные настройки для синхронных потребителей: `ReminderController.settings` и язык текстов
 * [ReminderNotifier]. Часовой пояс берётся у устройства при каждом обращении: после `ACTION_TIMEZONE_CHANGED`
 * Android обновляет пояс процесса, и `replan()` видит новый.
 */
class ReminderSettingsCache(private val zone: () -> ZoneId = ZoneId::systemDefault) {
    @Volatile var prefs: ReminderPrefs = ReminderPrefs()

    fun settings(): ReminderSettings = ReminderSettings(prefs.time, zone())

    /** До выбора языка — английский, как у остальных служебных уведомлений. */
    fun language(): Language = prefs.language ?: Language.EN
}

/**
 * Вход Android-части Вечернего_напоминания в общий `ReminderController` (конфликт 6). Политику не повторяет:
 * перед каждым событием читает настройки из DataStore ([load]), потому что процесс мог быть запущен будильником
 * или системным сообщением до чтения настроек, и передаёт событие контроллеру.
 *
 * Напоминания работают только после выбора языка и действующего согласия ([ready]). Иначе [replan] выключает
 * их: отменяет будильники и уведомление ([cancelDevice]) и сбрасывает состояние контроллера в памяти. Поэтому
 * напоминание не приходит до согласия, после его отзыва и после «Удалить все данные» (15.6).
 */
class EveningReminders(
    private val controller: ReminderController,
    private val cache: ReminderSettingsCache,
    private val load: suspend () -> ReminderPrefs,
    private val ready: suspend () -> Boolean,
    private val cancelDevice: () -> Unit,
) {
    /** Для `SensorServiceDependencies.reminders`: таймер сессии показывает напоминание в минуту показа (12.25). */
    val session: SessionReminders = controller.asSessionReminders()

    /** Для настроек и экрана пояснения о точном будильнике (12.23, 12.24). */
    val replanner: ReminderReplanner = ReminderReplanner { replan() }

    /** Запуск процесса, смена пояса, времени, разрешения, Времени_вечернего_диалога или согласия. */
    suspend fun replan() {
        refresh()
        if (ready()) controller.replan() else disable()
    }

    /** Будильник показа (12.1). Возвращает `true`, если напоминание показано. */
    suspend fun fire(key: ReminderKey): Boolean {
        refresh()
        if (!ready()) {
            disable()
            return false
        }
        return controller.fire(key)
    }

    suspend fun snooze(key: ReminderKey): Boolean = refreshed { controller.onSnooze(key) }

    suspend fun dismiss(key: ReminderKey): Boolean = refreshed { controller.onDismiss(key) }

    suspend fun deadline(day: LocalDate): Boolean = refreshed { controller.onDeadline(day) }

    /** «Начать» или нажатие на напоминание [key] (12.1). */
    suspend fun start(key: ReminderKey): Boolean = refreshed { controller.onStart(key) }

    /** Вечерний диалог начат любым путём (12.22). */
    suspend fun dialogueStarted(): Boolean = refreshed { controller.onDialogueStarted() }

    /** После «Удалить все данные» (15.6). */
    suspend fun cancelAll() = disable()

    private suspend fun disable() {
        cancelDevice()
        controller.reset()
    }

    private suspend fun refresh() {
        cache.prefs = load()
    }

    private suspend fun refreshed(block: suspend () -> Boolean): Boolean {
        refresh()
        return block()
    }
}
