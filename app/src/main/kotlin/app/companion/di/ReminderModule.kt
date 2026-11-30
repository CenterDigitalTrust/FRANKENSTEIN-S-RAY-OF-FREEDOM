package app.companion.di

import android.content.Context
import app.companion.content.AppContent
import app.companion.core.reminder.ReminderController
import app.companion.core.reminder.ReminderLogStore
import app.companion.core.time.Clock
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.SettingsRepository
import app.companion.reminder.AndroidReminderEffects
import app.companion.reminder.EveningReminderScheduler
import app.companion.reminder.EveningReminders
import app.companion.reminder.ReminderNotifier
import app.companion.reminder.ReminderPrefs
import app.companion.reminder.ReminderSettingsCache
import app.companion.screens.StartDestination
import app.companion.ui.consent.ConsentText
import app.companion.ui.navigation.Routes
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Вечернее_напоминание (12.1, 12.19–12.25, конфликт 6): один `ReminderController` на процесс. Его получают
 * будильники и кнопки уведомления (через [EveningReminders] и `ReminderReceiver`), таймер Sensor_Service
 * (`asSessionReminders()`), настройки и экран пояснения о точном будильнике (`ReminderReplanner`) и вечерний
 * диалог (`onDialogueStarted`, 12.22). Журнал_напоминаний — `EncryptedReminderLogStore` из [DataModule].
 */
@Module
@InstallIn(SingletonComponent::class)
object ReminderModule {

    @Provides
    @Singleton
    fun reminderSettingsCache(): ReminderSettingsCache = ReminderSettingsCache()

    @Provides
    @Singleton
    fun reminderScheduler(@ApplicationContext context: Context): EveningReminderScheduler = EveningReminderScheduler(context)

    @Provides
    @Singleton
    fun reminderNotifier(@ApplicationContext context: Context, cache: ReminderSettingsCache): ReminderNotifier =
        ReminderNotifier(context, cache::language)

    @Provides
    @Singleton
    fun reminderEffects(scheduler: EveningReminderScheduler, notifier: ReminderNotifier): AndroidReminderEffects =
        AndroidReminderEffects(scheduler, notifier)

    @Provides
    @Singleton
    fun reminderController(
        store: ReminderLogStore,
        effects: AndroidReminderEffects,
        cache: ReminderSettingsCache,
        clock: Clock,
    ): ReminderController = ReminderController(store, effects, cache::settings, clock)

    @Provides
    @Singleton
    fun eveningReminders(
        controller: ReminderController,
        cache: ReminderSettingsCache,
        effects: AndroidReminderEffects,
        settings: SettingsRepository,
        consents: ConsentRepository,
        content: AppContent,
    ): EveningReminders = EveningReminders(
        controller = controller,
        cache = cache,
        load = { settings.current().let { ReminderPrefs(it.eveningTime, it.language) } },
        // Напоминания только после выбора языка и действующего согласия: тот же признак, что и начальный экран `home`.
        ready = {
            StartDestination.of(settings.current().language, content.availableLanguages, consents.current(), ConsentText.VERSION)
                .route == Routes.HOME
        },
        cancelDevice = effects::cancelAll,
    )
}
