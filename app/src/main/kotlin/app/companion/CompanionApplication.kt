package app.companion

import android.app.Application
import app.companion.core.record.SessionStore
import app.companion.core.reminder.ReminderLogStore
import app.companion.data.settings.SettingsRepository
import app.companion.data.work.RetentionHost
import app.companion.data.work.RetentionRunner
import app.companion.di.ApplicationScope
import app.companion.reminder.EveningReminders
import app.companion.notifications.AppChannels
import app.companion.sensors.SensorServiceDependencies
import app.companion.session.AppSensorServiceDependencies
import app.companion.speech.PromptChannels
import app.companion.startup.AppStartup
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Приложение Companion (задача 27.1): граф Hilt, каналы уведомлений, зависимости Sensor_Service и действия
 * при запуске процесса ([AppStartup]: `closeOpenRecordsAfterCrash`, затем `RetentionWork.schedule`).
 *
 * [RetentionHost]: `RetentionWorker` создаётся стандартной фабрикой WorkManager с `(Context, WorkerParameters)`
 * и берёт [RetentionRunner] отсюда. Срок хранения читается при каждом запуске работы (15.8).
 *
 * Работает в Базовом_режиме, пока Пользователь не введёт API_ключ в настройках и не включит Согласие_на_OpenAI (16.4).
 *
 * План Вечернего_напоминания пересчитывается при каждом запуске процесса (`ReminderController.replan()` через
 * [EveningReminders]): `RECEIVE_BOOT_COMPLETED` нет в 2.5, поэтому после перезагрузки или принудительной остановки
 * будильники восстанавливаются, когда Пользователь открывает приложение (конфликт 6).
 */
@HiltAndroidApp
class CompanionApplication : Application(), RetentionHost {

    @Inject lateinit var sessionStore: SessionStore

    @Inject lateinit var reminderLogStore: ReminderLogStore

    @Inject lateinit var settingsRepository: SettingsRepository

    @Inject lateinit var sensorDependencies: AppSensorServiceDependencies

    @Inject lateinit var startup: AppStartup

    @Inject lateinit var reminders: EveningReminders

    @Inject @field:ApplicationScope lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        AppChannels.ensure(this)
        PromptChannels.ensure(this)
        SensorServiceDependencies.install(sensorDependencies)
        startup.run()
        scope.launch {
            try {
                reminders.replan()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Будильник не поставлен; план пересчитается при следующем запуске или системном событии.
            }
        }
    }

    override fun retentionRunner(): RetentionRunner =
        RetentionRunner(sessionStore, reminderLogStore, { settingsRepository.current().retention })
}
