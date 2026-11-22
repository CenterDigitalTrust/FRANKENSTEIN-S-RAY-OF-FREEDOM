package app.companion.data.store

import app.companion.core.crypto.AesGcmCipher
import app.companion.core.crypto.RecordCipherException
import app.companion.core.reminder.MissReason
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderLog
import app.companion.core.reminder.ReminderOutcome
import app.companion.core.reminder.ReminderShow
import app.companion.core.time.Timestamp
import app.companion.data.crypto.KeyUnavailableException
import app.companion.data.db.ReminderClaimEntity
import app.companion.data.db.ReminderDao
import app.companion.data.db.ReminderLogEntity
import app.companion.data.db.TransactionRunner
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EncryptedReminderLogStoreTest {

    private val aes = AesGcmCipher({ SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") })
    private val cipher = ControlledCipher(aes)
    private val dao = FakeReminderDao()
    private val store = EncryptedReminderLogStore(dao, cipher, FakeReminderTransactions(dao), EmptyCoroutineContext)

    private val day = LocalDate.of(2024, 3, 31)

    @Test
    fun claimShowSucceedsOnlyOncePerKey() = runTest {
        val key = ReminderKey(day, 1)
        val results = (1..5).map { async { store.claimShow(key) } }.awaitAll()
        assertEquals(1, results.count { it })
        assertTrue(store.claimShow(ReminderKey(day, 2)))
        assertTrue(store.claimShow(ReminderKey(day.plusDays(1), 1)))
        assertFalse(store.claimShow(ReminderKey(day, 2)))
        assertEquals(setOf("2024-03-31" to 1, "2024-03-31" to 2, "2024-04-01" to 1), dao.claims)
    }

    @Test
    fun upsertRoundTripsAndOnlyCiphertextReachesDao() = runTest {
        val log = fullLog(day)
        store.upsert(log)
        assertEquals(log, store.get(day))
        assertNull(store.get(day.plusDays(1)))

        val row = dao.logs.getValue("2024-03-31")
        assertEquals("Europe/Kyiv", row.zoneId)
        val plain = ReminderLogColumns.encode(log)
        assertFalse(contains(row.iv + row.payload, plain))
        assertFalse(contains(row.payload, "DISMISSED_FINAL".toByteArray()))
        assertArrayEquals(plain, aes.decrypt(SealedColumns.join(row.iv, row.payload)))

        val updated = log.copy(outcome = ReminderOutcome.STARTED, missReason = null)
        store.upsert(updated)
        assertEquals(updated, store.get(day))
        assertEquals(1, dao.logs.size)
    }

    @Test
    fun encryptionFailureLeavesStoredLogUnchanged() = runTest {
        val log = fullLog(day)
        store.upsert(log)
        cipher.failEncrypt = KeyUnavailableException("no key")
        try {
            store.upsert(log.copy(outcome = ReminderOutcome.STARTED))
            fail("exception expected")
        } catch (expected: KeyUnavailableException) {
        }
        cipher.failEncrypt = null
        assertEquals(log, store.get(day))
    }

    @Test
    fun rowWithPayloadOfAnotherDayIsRejected() = runTest {
        store.upsert(fullLog(day))
        val other = dao.logs.getValue("2024-03-31")
        dao.logs["2024-04-01"] = ReminderLogEntity("2024-04-01", other.zoneId, other.iv, other.payload)
        try {
            store.get(day.plusDays(1))
            fail("exception expected")
        } catch (expected: RecordCipherException) {
        }
    }

    @Test
    fun payloadThatIsNotReminderLogIsRejected() = runTest {
        val (iv, payload) = SealedColumns.split(aes.encrypt("{\"kind\":\"EVENING\"}".toByteArray()))
        dao.logs["2024-03-31"] = ReminderLogEntity("2024-03-31", "Europe/Kyiv", iv, payload)
        try {
            store.get(day)
            fail("exception expected")
        } catch (expected: RecordCipherException) {
        }
    }

    @Test
    fun deleteOlderThanRemovesLogsAndClaimsBeforeCutoff() = runTest {
        val days = listOf(LocalDate.of(2023, 12, 31), LocalDate.of(2024, 3, 9), LocalDate.of(2024, 3, 10), LocalDate.of(2024, 3, 11))
        days.forEach {
            store.upsert(fullLog(it))
            store.claimShow(ReminderKey(it, 1))
        }
        assertEquals(2, store.deleteOlderThan(LocalDate.of(2024, 3, 10)))
        assertEquals(setOf("2024-03-10", "2024-03-11"), dao.logs.keys)
        assertEquals(setOf("2024-03-10" to 1, "2024-03-11" to 1), dao.claims)
        // Сутки до срока снова можно занять, но журналов нет.
        assertNull(store.get(LocalDate.of(2024, 3, 9)))
        assertEquals(0, store.deleteOlderThan(LocalDate.of(2024, 3, 10)))
    }

    @Test
    fun deleteOlderThanRollsBackOnFailure() = runTest {
        store.upsert(fullLog(day))
        store.claimShow(ReminderKey(day, 1))
        dao.failOn = "deleteClaimsBefore"
        try {
            store.deleteOlderThan(day.plusDays(1))
            fail("exception expected")
        } catch (expected: RuntimeException) {
        }
        assertEquals(setOf("2024-03-31"), dao.logs.keys)
        assertEquals(setOf("2024-03-31" to 1), dao.claims)
    }

    @Test
    fun deleteAllRemovesLogsAndClaims() = runTest {
        store.upsert(fullLog(day))
        store.claimShow(ReminderKey(day, 1))
        store.deleteAll()
        assertTrue(dao.logs.isEmpty())
        assertTrue(dao.claims.isEmpty())
        assertNull(store.get(day))
        assertTrue(store.claimShow(ReminderKey(day, 1)))
    }

    @Test
    fun dayKeyOrderMatchesDateOrder() {
        val dates = listOf(
            LocalDate.of(2024, 1, 9), LocalDate.of(2024, 1, 10), LocalDate.of(2024, 10, 1),
            LocalDate.of(2023, 12, 31), LocalDate.of(999, 1, 1), LocalDate.of(2024, 2, 29),
        )
        assertEquals(dates.sorted(), dates.sortedBy(ReminderLogColumns::dayKey))
        assertEquals("0999-01-01", ReminderLogColumns.dayKey(LocalDate.of(999, 1, 1)))
    }

    private fun ts(s: Long) = Timestamp(s, "Europe/Kyiv")

    private fun fullLog(d: LocalDate): ReminderLog {
        val base = d.toEpochDay() * 86_400 + 18 * 3_600
        return ReminderLog(
            day = d,
            zoneId = "Europe/Kyiv",
            scheduledAt = ts(base),
            shows = listOf(ReminderShow(1, ts(base), true), ReminderShow(2, ts(base + 3_660), false)),
            snoozes = listOf(ts(base + 60)),
            outcome = ReminderOutcome.MISSED,
            outcomeAt = ts(base + 3_700),
            missReason = MissReason.DISMISSED_FINAL,
        )
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { i -> needle.indices.all { haystack[i + it] == needle[it] } }
}

/** [ReminderDao] в памяти с семантикой SQL: `INSERT OR IGNORE` по (day, ordinal), `day < :cutoff` по строкам. */
class FakeReminderDao : ReminderDao {
    val logs = LinkedHashMap<String, ReminderLogEntity>()
    val claims = LinkedHashSet<Pair<String, Int>>()
    var failOn: String? = null
    private var rowId = 0L

    private fun step(name: String) {
        if (failOn == name) throw RuntimeException("dao failure injected")
    }

    override suspend fun insertClaim(claim: ReminderClaimEntity): Long {
        step("insertClaim")
        return if (claims.add(claim.day to claim.ordinal)) ++rowId else -1L
    }

    override suspend fun upsertLog(log: ReminderLogEntity) {
        step("upsertLog"); logs[log.day] = log
    }

    override suspend fun log(day: String): ReminderLogEntity? = logs[day]

    override suspend fun deleteLogsBefore(cutoffDay: String): Int {
        step("deleteLogsBefore")
        val old = logs.keys.filter { it < cutoffDay }
        old.forEach(logs::remove)
        return old.size
    }

    override suspend fun deleteClaimsBefore(cutoffDay: String): Int {
        step("deleteClaimsBefore")
        val old = claims.filter { it.first < cutoffDay }
        claims.removeAll(old.toSet())
        return old.size
    }

    override suspend fun deleteAllLogs() {
        step("deleteAllLogs"); logs.clear()
    }

    override suspend fun deleteAllClaims() {
        step("deleteAllClaims"); claims.clear()
    }
}

/** Транзакция над [FakeReminderDao]: откат обеих таблиц при исключении. */
class FakeReminderTransactions(private val dao: FakeReminderDao) : TransactionRunner {
    override suspend fun <T> inTransaction(block: suspend () -> T): T {
        val logs = LinkedHashMap(dao.logs)
        val claims = LinkedHashSet(dao.claims)
        return try {
            block()
        } catch (e: Throwable) {
            dao.logs.clear(); dao.logs.putAll(logs)
            dao.claims.clear(); dao.claims.addAll(claims)
            throw e
        }
    }
}
