package app.companion.ui.records

import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.DaySummary
import app.companion.core.record.DaySummaryRecord
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.SessionStore
import app.companion.core.time.Timestamp

internal const val ZONE = "Europe/Kyiv"

internal fun ts(seconds: Long) = Timestamp(seconds, ZONE)

internal fun activeRecord(
    id: String,
    start: Long,
    end: Long?,
    reason: CloseReason? = CloseReason.USER_STOP,
) = ActiveSessionRecord(
    id = RecordId(id),
    startedAt = ts(start),
    endedAt = end?.let(::ts),
    closeReason = reason,
    pauses = emptyList(),
    triggers = emptyList(),
    agenda = emptyList(),
    replacements = emptyList(),
    escalations = emptyList(),
    positiveCount = 0,
)

internal val sampleSummary = DaySummary(
    rating = DayRating.Value(4),
    wentWell = listOf("Called the trusted person"),
    difficult = listOf("Long wait at the bus stop"),
    plan = null,
)

internal fun eveningRecord(id: String, start: Long, summary: DaySummaryRecord?) = EveningRecord(
    id = RecordId(id),
    startedAt = ts(start),
    endedAt = ts(start + 600),
    closeReason = CloseReason.DIALOGUE_COMPLETED,
    rating = DayRating.Value(4),
    turns = emptyList(),
    situations = emptyList(),
    positiveCount = 1,
    remarkCount = 0,
    replacements = emptyList(),
    escalations = emptyList(),
    plan = null,
    summary = summary,
)

/** Хранилище, у которого чтение списка или записи завершается ошибкой, как при недоступном ключе. */
internal class UnreadableStore(private val inner: SessionStore) : SessionStore by inner {
    var failList = false
    var failGet = false
    var failDelete = false

    override suspend fun list(): List<RecordHeader> {
        if (failList) throw IllegalStateException("list failure injected")
        return inner.list()
    }

    override suspend fun get(id: RecordId) =
        if (failGet) throw IllegalStateException("get failure injected") else inner.get(id)

    override suspend fun delete(id: RecordId) {
        if (failDelete) throw IllegalStateException("delete failure injected")
        inner.delete(id)
    }
}
