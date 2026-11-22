package app.companion.data.work

import app.companion.core.FakeClock
import app.companion.core.InMemoryReminderLogStore
import app.companion.core.InMemorySessionStore
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderLog
import app.companion.core.retention.RetentionPeriod
import app.companion.core.time.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RetentionRunnerTest {

    private val zone = ZoneId.of("Europe/Kyiv")
    private val now = Instant.parse("2024-03-20T09:00:00Z")
    private val clock = FakeClock(now, zone)
    private val sessions = InMemorySessionStore()
    private val logs = InMemoryReminderLogStore()

    @Test
    fun noPeriodMeansNoCutoff() {
        assertNull(RetentionPlan.cutoffs(RetentionPeriod.NONE, now, zone))
        assertEquals(emptyList<RecordId>(), RetentionPlan.expired(listOf(header("a", ended = 0)), RetentionPeriod.NONE, now))
    }

    @Test
    fun cutoffsUseEndOfPeriodAndLocalDate() {
        val cutoffs = RetentionPlan.cutoffs(RetentionPeriod.DAYS_7, now, zone)!!
        assertEquals(now.minus(Duration.ofDays(7)), cutoffs.records)
        assertEquals(LocalDate.of(2024, 3, 13), cutoffs.reminderDays)
    }

    @Test
    fun expiredCountsFromSessionEndAndKeepsOpenRecords() {
        val cutoff = now.minus(Duration.ofDays(30)).epochSecond
        val headers = listOf(
            header("old", ended = cutoff - 1),
            header("boundary", ended = cutoff),
            // Начата до границы, закончена после: с окончания прошло меньше срока.
            header("long", started = cutoff - 3_600, ended = cutoff + 60),
            header("open", started = cutoff - 86_400, ended = null),
            header("fresh", ended = now.epochSecond - 60),
        )
        assertEquals(listOf(RecordId("old")), RetentionPlan.expired(headers, RetentionPeriod.DAYS_30, now))
    }

    @Test
    fun runDeletesExpiredRecordsAndReminderLogs() = runTest {
        val day = 86_400L
        sessions.upsert(active("old", end = now.epochSecond - 8 * day))
        sessions.upsert(active("new", end = now.epochSecond - 6 * day))
        logs.upsert(log(LocalDate.of(2024, 3, 12)))
        logs.upsert(log(LocalDate.of(2024, 3, 13)))
        logs.claimShow(ReminderKey(LocalDate.of(2024, 3, 12), 1))

        val result = RetentionRunner(sessions, logs, { RetentionPeriod.DAYS_7 }, clock).run()

        assertEquals(RetentionResult(deletedRecords = 1, deletedReminderLogs = 1, complete = true), result)
        assertEquals(setOf(RecordId("new")), sessions.snapshot().keys)
        assertEquals(setOf(LocalDate.of(2024, 3, 13)), logs.snapshot().keys)
        assertTrue(logs.claims().isEmpty())
    }

    @Test
    fun runWithoutPeriodDeletesNothing() = runTest {
        sessions.upsert(active("old", end = 0))
        logs.upsert(log(LocalDate.of(2000, 1, 1)))

        val result = RetentionRunner(sessions, logs, { RetentionPeriod.NONE }, clock).run()

        assertEquals(RetentionResult.Nothing, result)
        assertEquals(1, sessions.snapshot().size)
        assertEquals(1, logs.snapshot().size)
    }

    @Test
    fun reminderStoreFailureStillDeletesRecords() = runTest {
        sessions.upsert(active("old", end = 0))
        logs.failAll = true

        val result = RetentionRunner(sessions, logs, { RetentionPeriod.DAYS_90 }, clock).run()

        assertFalse(result.complete)
        assertEquals(1, result.deletedRecords)
        assertTrue(sessions.snapshot().isEmpty())
    }

    @Test
    fun unreadableSettingsDeleteNothing() = runTest {
        sessions.upsert(active("old", end = 0))

        val result = RetentionRunner(sessions, logs, { error("settings unavailable") }, clock).run()

        assertFalse(result.complete)
        assertEquals(1, sessions.snapshot().size)
    }

    private fun ts(s: Long) = Timestamp(s, zone.id)

    private fun header(id: String, started: Long? = null, ended: Long?) = RecordHeader(
        id = RecordId(id),
        kind = RecordKind.ACTIVE_SESSION,
        startedAt = ts(started ?: ((ended ?: 0) - 600)),
        endedAt = ended?.let(::ts),
        closeReason = ended?.let { CloseReason.USER_STOP },
    )

    private fun active(id: String, end: Long) = ActiveSessionRecord(
        id = RecordId(id), startedAt = ts(end - 600), endedAt = ts(end), closeReason = CloseReason.USER_STOP,
        pauses = emptyList(), triggers = emptyList(), agenda = emptyList(), replacements = emptyList(),
        escalations = emptyList(), positiveCount = 0,
    )

    private fun log(day: LocalDate) = ReminderLog(
        day = day,
        zoneId = zone.id,
        scheduledAt = Timestamp.of(day.atTime(21, 0).atZone(zone).toInstant(), zone),
    )
}
