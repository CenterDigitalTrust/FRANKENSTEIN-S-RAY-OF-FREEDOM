package app.companion.core.retention

import app.companion.core.record.RecordId
import app.companion.core.record.SessionRecord
import java.time.Duration
import java.time.Instant

/** Срок хранения Записей_сессий (15.8). [NONE]: срок не задан, автоматически ничего не удаляется. */
enum class RetentionPeriod(val days: Long?) {
    DAYS_7(7), DAYS_30(30), DAYS_90(90), NONE(null),
}

/**
 * Какие Записи_сессий удалить по сроку хранения (15.8). Возраст считается от окончания сессии:
 * запись удаляется, если с [SessionRecord.endedAt] прошло больше срока. Открытые записи
 * (без времени окончания) не удаляются. Оставшиеся записи ([retained]) — единственный вход
 * для анализа Истории, поэтому удалённые записи в нём не участвуют (20.6).
 */
object RetentionPolicy {

    /** Граница: удаляются записи с окончанием строго раньше неё; null, если срок не задан. */
    fun cutoff(period: RetentionPeriod, now: Instant): Instant? =
        period.days?.let { now.minus(Duration.ofDays(it)) }

    fun isExpired(record: SessionRecord, period: RetentionPeriod, now: Instant): Boolean {
        val cutoff = cutoff(period, now) ?: return false
        val ended = record.endedAt?.toInstant() ?: return false
        return ended.isBefore(cutoff)
    }

    /** Идентификаторы записей к удалению, отсортированы по значению. */
    fun toDelete(records: List<SessionRecord>, period: RetentionPeriod, now: Instant): List<RecordId> =
        records.filter { isExpired(it, period, now) }.map { it.id }.sortedBy { it.value }

    fun retained(records: List<SessionRecord>, period: RetentionPeriod, now: Instant): List<SessionRecord> =
        records.filterNot { isExpired(it, period, now) }
}
