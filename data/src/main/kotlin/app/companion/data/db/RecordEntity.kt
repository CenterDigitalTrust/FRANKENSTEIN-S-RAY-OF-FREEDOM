package app.companion.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Строка таблицы `records`. Открыты только служебные колонки (design.md, «Компромисс шифрования», 15.1):
 * идентификатор, вид, время начала и окончания с часовым поясом, статус и причина закрытия.
 * Всё содержимое Записи_сессии — шифротекст AES-256-GCM `RecordCodec.encode(record)`:
 * [iv] (12 байт) и [payload] (шифротекст с тегом 128 бит).
 */
@Entity(tableName = "records", indices = [Index("started_at")])
class RecordEntity(
    @PrimaryKey val id: String,
    /** `RecordKind.name`. */
    val kind: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "started_zone") val startedZone: String,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    @ColumnInfo(name = "ended_zone") val endedZone: String?,
    /** [STATUS_OPEN] или [STATUS_CLOSED]. */
    val status: String,
    /** `CloseReason.name` или null у открытой записи. */
    @ColumnInfo(name = "close_reason") val closeReason: String?,
    val iv: ByteArray,
    val payload: ByteArray,
) {
    companion object {
        const val STATUS_OPEN = "OPEN"
        const val STATUS_CLOSED = "CLOSED"
    }
}

/** Служебные колонки записи для списка (15.4) без чтения шифротекста. */
class RecordHeaderRow(
    val id: String,
    val kind: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "started_zone") val startedZone: String,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    @ColumnInfo(name = "ended_zone") val endedZone: String?,
    @ColumnInfo(name = "close_reason") val closeReason: String?,
)

/** Заголовок журнала открытой записи (14.10): только служебные данные, как в `records`. */
@Entity(tableName = "open_records")
class OpenRecordEntity(
    @PrimaryKey val id: String,
    val kind: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "started_zone") val startedZone: String,
)

/** Событие журнала открытой записи: `RecordCodec.encodeEvent(event)` под AES-GCM, по порядку [seq]. */
@Entity(tableName = "open_events", primaryKeys = ["record_id", "seq"])
class OpenEventEntity(
    @ColumnInfo(name = "record_id") val recordId: String,
    val seq: Long,
    val iv: ByteArray,
    val payload: ByteArray,
)
