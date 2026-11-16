package app.companion.data.store

import android.database.sqlite.SQLiteFullException
import app.companion.core.crypto.AesGcmCipher
import app.companion.core.escalation.ContactRole
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.DialogueTurn
import app.companion.core.record.EveningRecord
import app.companion.core.record.OpenRecordHeader
import app.companion.core.record.PauseExit
import app.companion.core.record.PausePeriod
import app.companion.core.record.RecommendationMark
import app.companion.core.record.RecommendationRecord
import app.companion.core.record.RecordAssembler
import app.companion.core.record.RecordCodec
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SaveResult
import app.companion.core.record.Speaker
import app.companion.core.record.StorageFailure
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TomorrowPlanRecord
import app.companion.core.record.TurnType
import app.companion.core.time.Timestamp
import app.companion.data.crypto.KeyUnavailableException
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedSessionStoreTest {

    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val aes = AesGcmCipher({ key })
    private val dao = FakeRecordDao()
    private val cipher = ControlledCipher(aes)
    private val store = EncryptedSessionStore(dao, cipher, FakeTransactions(dao), EmptyCoroutineContext)

    @Test
    fun upsertWithSameIdReplacesRecord() = runTest {
        val first = active("a", 1_000)
        val second = first.copy(positiveCount = 7)
        assertEquals(SaveResult.Saved, store.upsert(first))
        assertEquals(SaveResult.Saved, store.upsert(second))
        assertEquals(SaveResult.Saved, store.upsert(second))
        assertEquals(1, store.list().size)
        assertEquals(second, store.get(RecordId("a")))
    }

    @Test
    fun onlyCiphertextReachesDao() = runTest {
        val record = evening("e", 2_000)
        store.upsert(record)
        val row = dao.records.getValue("e")
        val plain = RecordCodec.encode(record)
        assertFalse(contains(row.payload, "Позвонил куратору".toByteArray()))
        assertFalse(contains(row.payload, "\"kind\"".toByteArray()))
        assertFalse(contains(row.iv + row.payload, plain))
        assertArrayEquals(plain, aes.decrypt(SealedColumns.join(row.iv, row.payload)))
        // Служебные колонки открыты.
        assertEquals(RecordKind.EVENING.name, row.kind)
        assertEquals(2_000L, row.startedAt)
        assertEquals(CloseReason.DIALOGUE_COMPLETED.name, row.closeReason)

        val header = OpenRecordHeader(RecordId("j"), RecordKind.EVENING, ts(3_000))
        store.beginJournal(header)
        store.journal(RecordEvent.Turn(record.turns.first().copy(at = ts(3_001))), header.id)
        val event = dao.openEvents.single()
        assertFalse(contains(event.payload, "Позвонил куратору".toByteArray()))
    }

    @Test
    fun cipherFailureSavesNothing() = runTest {
        val kept = active("a", 1_000)
        store.upsert(kept)
        cipher.failEncrypt = KeyUnavailableException("key gone")
        assertEquals(SaveResult.Failed(StorageFailure.KEY_UNAVAILABLE), store.upsert(active("b", 2_000)))
        assertEquals(SaveResult.Failed(StorageFailure.KEY_UNAVAILABLE), store.upsert(kept.copy(positiveCount = 9)))
        cipher.failEncrypt = null
        assertEquals(listOf("a"), store.list().map { it.id.value })
        assertEquals(kept, store.get(RecordId("a")))
    }

    @Test
    fun daoFailureInTransactionRollsBackWholeSave() = runTest {
        val kept = active("a", 1_000)
        store.upsert(kept)
        val header = OpenRecordHeader(RecordId("b"), RecordKind.ACTIVE_SESSION, ts(2_000))
        store.beginJournal(header)
        store.journal(RecordEvent.Positive(ts(2_010)), header.id)

        // Запись пишется, а удаление журнала падает: вся транзакция откатывается.
        dao.failOn = "deleteOpenRecord"
        dao.failure = SQLiteFullException("disk full")
        val closed = active("b", 2_000, end = 2_100)
        assertEquals(SaveResult.Failed(StorageFailure.NO_SPACE), store.upsert(closed))
        assertNull(store.get(RecordId("b")))
        assertEquals(1, dao.openRecords.size)
        assertEquals(1, dao.openEvents.size)
        assertEquals(kept, store.get(RecordId("a")))

        dao.failure = IllegalStateException("io")
        assertEquals(SaveResult.Failed(StorageFailure.IO), store.upsert(closed))
        dao.failOn = null
        assertEquals(SaveResult.Saved, store.upsert(closed))
        assertTrue(dao.openRecords.isEmpty() && dao.openEvents.isEmpty())
    }

    @Test
    fun crashRecoveryClosesRecordAtLastEvent() = runTest {
        val header = OpenRecordHeader(RecordId("s"), RecordKind.ACTIVE_SESSION, ts(1_000))
        val events = listOf(
            RecordEvent.PauseStarted(ts(1_010)),
            RecordEvent.Positive(ts(1_020)),
            RecordEvent.PauseEnded(ts(1_030), PauseExit.RESUME_PRESSED),
        )
        store.beginJournal(header)
        events.forEach { store.journal(it, header.id) }
        store.journal(RecordEvent.Positive(ts(1_040)), RecordId("unknown")) // журнала нет: пропускается

        assertEquals(listOf(header.id), store.closeOpenRecordsAfterCrash(Instant.ofEpochSecond(9_000)))
        val recovered = store.get(header.id)!!
        assertEquals(RecordAssembler.recover(header, events), recovered)
        assertEquals(ts(1_030), recovered.endedAt)
        assertEquals(CloseReason.CRASH_RECOVERED, recovered.closeReason)
        assertTrue(dao.openRecords.isEmpty() && dao.openEvents.isEmpty())
        assertEquals(emptyList<RecordId>(), store.closeOpenRecordsAfterCrash(Instant.ofEpochSecond(9_001)))
    }

    @Test
    fun crashRecoveryKeepsJournalWhenKeyUnavailable() = runTest {
        val header = OpenRecordHeader(RecordId("s"), RecordKind.EVENING, ts(1_000))
        store.beginJournal(header)
        store.journal(RecordEvent.Positive(ts(1_010)), header.id)
        cipher.failDecrypt = KeyUnavailableException("key gone")
        assertEquals(emptyList<RecordId>(), store.closeOpenRecordsAfterCrash(Instant.ofEpochSecond(2_000)))
        assertTrue(store.list().isEmpty())
        assertEquals(1, dao.openRecords.size)
        assertEquals(1, dao.openEvents.size)
    }

    @Test
    fun listIsNewestFirstAndDeletesWork() = runTest {
        store.upsert(active("old", 1_000))
        store.upsert(evening("mid", 2_000))
        store.upsert(active("new", 3_000))
        assertEquals(listOf("new", "mid", "old"), store.list().map { it.id.value })
        assertEquals(listOf("old", "mid"), store.range(Instant.ofEpochSecond(1_000), Instant.ofEpochSecond(3_000)).map { it.id.value })

        assertEquals(1, store.deleteOlderThan(Instant.ofEpochSecond(1_999, 500)))
        assertEquals(listOf("new", "mid"), store.list().map { it.id.value })
        assertEquals(0, store.deleteOlderThan(Instant.ofEpochSecond(2_000)))

        store.markRecommendation(RecordId("mid"), "r1", RecommendationMark.DONE, ts(2_500))
        store.delete(RecordId("mid"))
        assertNull(store.get(RecordId("mid")))
        assertTrue(dao.marks.isEmpty())
        assertEquals(listOf("new"), store.list().map { it.id.value })

        store.beginJournal(OpenRecordHeader(RecordId("open"), RecordKind.ACTIVE_SESSION, ts(4_000)))
        store.deleteAll()
        assertTrue(store.list().isEmpty())
        assertTrue(dao.openRecords.isEmpty())
    }

    @Test
    fun planMarksAreStoredWithTimeAndInRecord() = runTest {
        val id = RecordId("e")
        store.upsert(evening("e", 2_000))
        assertEquals(SaveResult.Saved, store.markRecommendation(id, "r1", RecommendationMark.NOT_SUITABLE, ts(90_000)))
        assertEquals(SaveResult.Saved, store.markRecommendation(id, "r2", RecommendationMark.DONE, ts(95_000)))

        val plan = (store.get(id) as EveningRecord).plan!!
        assertEquals(ts(90_000), plan.recommendations[0].notSuitableAt)
        assertEquals(ts(95_000), plan.recommendations[1].doneAt)
        assertEquals(listOf("r1", "r2"), plan.recommendations.map { it.id }) // порядок сохранён (13.4)

        assertEquals(
            listOf(
                PlanMark(id, "r1", RecommendationMark.NOT_SUITABLE, ts(90_000)),
                PlanMark(id, "r2", RecommendationMark.DONE, ts(95_000)),
            ),
            store.planMarks(id),
        )
        assertEquals(listOf("r2"), store.planMarksSince(Instant.ofEpochSecond(91_000)).map { it.recommendationId })

        assertEquals(
            SaveResult.Invalid(listOf(EncryptedSessionStore.RECOMMENDATION_MISSING)),
            store.markRecommendation(id, "absent", RecommendationMark.DONE, ts(96_000)),
        )
        assertEquals(
            SaveResult.Invalid(listOf(EncryptedSessionStore.RECORD_MISSING)),
            store.markRecommendation(RecordId("none"), "r1", RecommendationMark.DONE, ts(96_000)),
        )
    }

    @Test
    fun failedMarkLeavesRecordAndMarksUnchanged() = runTest {
        val id = RecordId("e")
        val record = evening("e", 2_000)
        store.upsert(record)
        dao.failOn = "insertPlanMarks"
        dao.failure = SQLiteFullException("disk full")
        assertEquals(
            SaveResult.Failed(StorageFailure.NO_SPACE),
            store.markRecommendation(id, "r1", RecommendationMark.DONE, ts(90_000)),
        )
        dao.failOn = null
        assertEquals(record, store.get(id))
        assertTrue(store.planMarks(id).isEmpty())
    }

    private fun ts(s: Long) = Timestamp(s, ZONE)

    private fun active(id: String, start: Long, end: Long? = start + 600) = ActiveSessionRecord(
        id = RecordId(id), startedAt = ts(start), endedAt = end?.let(::ts),
        closeReason = end?.let { CloseReason.USER_STOP },
        pauses = listOf(PausePeriod(ts(start + 10), ts(start + 20), PauseExit.RESUME_PRESSED)),
        triggers = emptyList(), agenda = emptyList(), replacements = emptyList(), escalations = emptyList(),
        positiveCount = 1,
    )

    private fun evening(id: String, start: Long) = EveningRecord(
        id = RecordId(id), startedAt = ts(start), endedAt = ts(start + 900), closeReason = CloseReason.DIALOGUE_COMPLETED,
        rating = DayRating.Value(4),
        turns = listOf(DialogueTurn(ts(start + 5), Speaker.USER, TurnType.ANSWER, "Позвонил куратору", false, TextSourceEvening.USER)),
        situations = emptyList(), positiveCount = 4, remarkCount = 1, replacements = emptyList(), escalations = emptyList(),
        plan = TomorrowPlanRecord(
            recommendations = listOf(
                RecommendationRecord("r1", "Позвони куратору утром", null, null),
                RecommendationRecord("r2", "Выйди на короткую прогулку", null, null),
            ),
            callRole = ContactRole.CURATOR,
            avoid = listOf("Избегай встреч в баре"),
            source = TextSourceEvening.BASE_MODE,
        ),
        summary = null,
    )

    private fun contains(hay: ByteArray, needle: ByteArray): Boolean =
        (0..hay.size - needle.size).any { i -> needle.indices.all { hay[i + it] == needle[it] } }

    private companion object {
        const val ZONE = "Europe/Kyiv"
    }
}
