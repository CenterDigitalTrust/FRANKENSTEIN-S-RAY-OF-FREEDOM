package app.companion.data.work

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking

/**
 * Источник [RetentionRunner] для [RetentionWorker]. Реализует `Application` в `:app`: воркер создаётся
 * стандартной фабрикой WorkManager и берёт зависимости из контекста приложения.
 */
interface RetentionHost {
    fun retentionRunner(): RetentionRunner
}

/**
 * Удаление по сроку хранения (15.8) в фоне. Работа синхронная: WorkManager вызывает [doWork] в своём
 * фоновом потоке. Данные Пользователя в `Data` и журналы не попадают, только число удалённых строк.
 */
class RetentionWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val host = applicationContext as? RetentionHost ?: return Result.failure()
        val result = runBlocking { host.retentionRunner().run() }
        val output = Data.Builder()
            .putInt(KEY_DELETED_RECORDS, result.deletedRecords)
            .putInt(KEY_DELETED_REMINDER_LOGS, result.deletedReminderLogs)
            .build()
        return when {
            result.complete -> Result.success(output)
            runAttemptCount < MAX_RETRIES -> Result.retry()
            // Периодическая работа всё равно запустится в следующий период.
            else -> Result.failure(output)
        }
    }

    companion object {
        const val PERIODIC_WORK = "companion_retention_periodic"
        const val STARTUP_WORK = "companion_retention_startup"
        const val KEY_DELETED_RECORDS = "deleted_records"
        const val KEY_DELETED_REMINDER_LOGS = "deleted_reminder_logs"
        const val PERIOD_HOURS = 24L
        const val MAX_RETRIES = 3
    }
}

/** Планирование [RetentionWorker]. `:app` вызывает [schedule] при каждом запуске процесса (27.1). */
object RetentionWork {

    /**
     * Уникальная периодическая работа раз в 24 часа (существующая сохраняется) и разовый запуск сейчас.
     * Повторный вызов, пока разовый запуск ждёт выполнения, второй запуск не добавляет.
     */
    fun schedule(context: Context) {
        val work = WorkManager.getInstance(context.applicationContext)
        work.enqueueUniquePeriodicWork(
            RetentionWorker.PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequest.Builder(RetentionWorker::class.java, RetentionWorker.PERIOD_HOURS, TimeUnit.HOURS)
                .build(),
        )
        work.enqueueUniqueWork(
            RetentionWorker.STARTUP_WORK,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequest.Builder(RetentionWorker::class.java).build(),
        )
    }
}
