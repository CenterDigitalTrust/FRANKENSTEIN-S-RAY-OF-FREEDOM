package app.companion.data.work

import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.SessionStore
import app.companion.core.reminder.ReminderLogStore
import app.companion.core.retention.RetentionPeriod
import app.companion.core.retention.RetentionPolicy
import app.companion.core.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

/** Границы удаления по сроку хранения (15.8): удаляется всё, что строго раньше границ. */
data class RetentionCutoffs(
    /** Записи_сессий с окончанием сессии раньше этого момента. */
    val records: Instant,
    /** Журналы_напоминаний за сутки раньше этой даты, то есть сутки, закончившиеся до [records]. */
    val reminderDays: LocalDate,
)

/** Что удалять по сроку хранения. Чистые функции без хранилищ и Android. */
object RetentionPlan {

    /** Границы для [period] в момент [now]; null, если срок не задан ([RetentionPeriod.NONE]). */
    fun cutoffs(period: RetentionPeriod, now: Instant, zone: ZoneId): RetentionCutoffs? {
        val records = RetentionPolicy.cutoff(period, now) ?: return null
        return RetentionCutoffs(records, records.atZone(zone).toLocalDate())
    }

    /**
     * Записи_сессий, у которых с окончания сессии прошло больше срока (15.8), по заголовкам без расшифровки.
     * Открытые записи (без окончания) не удаляются. Совпадает с [RetentionPolicy.isExpired] для полных записей.
     */
    fun expired(headers: List<RecordHeader>, period: RetentionPeriod, now: Instant): List<RecordId> {
        val cutoff = RetentionPolicy.cutoff(period, now) ?: return emptyList()
        return headers
            .filter { h -> h.endedAt?.toInstant()?.isBefore(cutoff) == true }
            .map { it.id }
            .sortedBy { it.value }
    }
}

/** Итог одного запуска. [complete] = false, если какое-то хранилище не удалось почистить; повторный запуск безопасен. */
data class RetentionResult(
    val deletedRecords: Int,
    val deletedReminderLogs: Int,
    val complete: Boolean,
) {
    companion object {
        val Nothing = RetentionResult(0, 0, complete = true)
    }
}

/**
 * Удаление по сроку хранения (15.8): Записи_сессий по времени окончания и Журналы_напоминаний за сутки до
 * границы. Срок читается при каждом запуске, поэтому смена срока в настройках действует со следующего запуска.
 * Если срок не задан, ничего не удаляется. Сбой одного хранилища не мешает чистить другое.
 *
 * Запускает [RetentionWorker] раз в 24 часа и при старте приложения.
 */
class RetentionRunner(
    private val sessions: SessionStore,
    private val reminderLogs: ReminderLogStore,
    private val period: suspend () -> RetentionPeriod,
    private val clock: Clock = Clock.System,
) {

    suspend fun run(): RetentionResult {
        val period = try {
            period()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return RetentionResult(0, 0, complete = false)
        }
        val now = clock.now()
        val cutoffs = RetentionPlan.cutoffs(period, now, clock.zone()) ?: return RetentionResult.Nothing
        val records = attempt { purgeRecords(period, now) }
        val logs = attempt { reminderLogs.deleteOlderThan(cutoffs.reminderDays) }
        return RetentionResult(
            deletedRecords = records ?: 0,
            deletedReminderLogs = logs ?: 0,
            complete = records != null && logs != null,
        )
    }

    /** Каждая запись удаляется отдельной операцией хранилища вместе с отметками плана и журналом. */
    private suspend fun purgeRecords(period: RetentionPeriod, now: Instant): Int {
        val ids = RetentionPlan.expired(sessions.list(), period, now)
        ids.forEach { sessions.delete(it) }
        return ids.size
    }

    private suspend fun attempt(block: suspend () -> Int): Int? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
