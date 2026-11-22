package app.companion.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.companion.core.crypto.AesGcmCipher
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.OpenRecordHeader
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SaveResult
import app.companion.core.time.Timestamp
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderLog
import app.companion.data.store.EncryptedReminderLogStore
import app.companion.data.store.EncryptedSessionStore
import java.time.Instant
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Room-слой на устройстве: SQL-запросы DAO, откат транзакции и восстановление журнала (14.9, 14.10, 15.4). */
@RunWith(AndroidJUnit4::class)
class CompanionDatabaseTest {

    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        CompanionDatabase::class.java,
    ).build()
    private val cipher = AesGcmCipher({ SecretKeySpec(ByteArray(32) { 7 }, "AES") })
    private val store = EncryptedSessionStore(db, cipher)

    @After
    fun close() = db.close()

    @Test
    fun upsertIsIdempotentAndListIsNewestFirst() = runBlocking {
        assertEquals(SaveResult.Saved, store.upsert(active("a", 1_000)))
        assertEquals(SaveResult.Saved, store.upsert(active("b", 2_000)))
        assertEquals(SaveResult.Saved, store.upsert(active("a", 1_000).copy(positiveCount = 5)))
        assertEquals(listOf("b", "a"), store.list().map { it.id.value })
        assertEquals(5, store.get(RecordId("a"))!!.positiveCount)
    }

    @Test
    fun transactionRollsBackOnFailure() = runBlocking {
        val runner = RoomTransactionRunner(db)
        val dao = db.recordDao()
        try {
            runner.inTransaction {
                dao.insertOpenRecord(OpenRecordEntity("x", RecordKind.ACTIVE_SESSION.name, 1, "UTC"))
                throw IllegalStateException("boom")
            }
            fail("exception expected")
        } catch (expected: IllegalStateException) {
        }
        assertNull(dao.openRecord("x"))
    }

    @Test
    fun crashRecoveryRestoresJournal() = runBlocking {
        val header = OpenRecordHeader(RecordId("s"), RecordKind.ACTIVE_SESSION, ts(1_000))
        store.beginJournal(header)
        store.journal(RecordEvent.Positive(ts(1_050)), header.id)
        assertEquals(listOf(header.id), store.closeOpenRecordsAfterCrash(Instant.ofEpochSecond(5_000)))
        val record = store.get(header.id)!!
        assertEquals(ts(1_050), record.endedAt)
        assertEquals(CloseReason.CRASH_RECOVERED, record.closeReason)
        assertTrue(db.recordDao().openRecords().isEmpty())
        assertTrue(db.recordDao().openEvents("s").isEmpty())
    }

    @Test
    fun reminderClaimIsInsertOrIgnoreAndRetentionUsesDayOrder() = runBlocking {
        val reminders = EncryptedReminderLogStore(db, cipher)
        val day = LocalDate.of(2024, 3, 10)
        assertTrue(reminders.claimShow(ReminderKey(day, 1)))
        assertFalse(reminders.claimShow(ReminderKey(day, 1)))
        assertTrue(reminders.claimShow(ReminderKey(day, 2)))

        val log = ReminderLog(day = day, zoneId = "Europe/Kyiv", scheduledAt = ts(1_000))
        reminders.upsert(log)
        reminders.upsert(log.copy(day = day.minusDays(1)))
        assertEquals(log, reminders.get(day))

        assertEquals(1, reminders.deleteOlderThan(day))
        assertNull(reminders.get(day.minusDays(1)))
        assertEquals(log, reminders.get(day))
        assertFalse(reminders.claimShow(ReminderKey(day, 1)))

        reminders.deleteAll()
        assertNull(reminders.get(day))
        assertTrue(reminders.claimShow(ReminderKey(day, 1)))
    }

    private fun ts(s: Long) = Timestamp(s, "Europe/Kyiv")

    private fun active(id: String, start: Long) = ActiveSessionRecord(
        id = RecordId(id), startedAt = ts(start), endedAt = ts(start + 60), closeReason = CloseReason.USER_STOP,
        pauses = emptyList(), triggers = emptyList(), agenda = emptyList(), replacements = emptyList(),
        escalations = emptyList(), positiveCount = 1,
    )
}
