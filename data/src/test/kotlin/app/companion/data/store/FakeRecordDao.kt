package app.companion.data.store

import app.companion.core.crypto.RecordCipher
import app.companion.core.crypto.Sealed
import app.companion.data.db.OpenEventEntity
import app.companion.data.db.OpenRecordEntity
import app.companion.data.db.PlanMarkEntity
import app.companion.data.db.RecordDao
import app.companion.data.db.RecordEntity
import app.companion.data.db.RecordHeaderRow
import app.companion.data.db.TransactionRunner

/**
 * [RecordDao] в памяти с семантикой SQL-запросов Room. [failOn] — имя метода, который бросит [failure].
 * Вместе с [FakeTransactions] даёт откат всех изменений транзакции при исключении.
 */
class FakeRecordDao : RecordDao {
    val records = LinkedHashMap<String, RecordEntity>()
    val openRecords = LinkedHashMap<String, OpenRecordEntity>()
    val openEvents = mutableListOf<OpenEventEntity>()
    val marks = LinkedHashMap<Triple<String, String, String>, PlanMarkEntity>()

    var failOn: String? = null
    var failure: Exception = RuntimeException("dao failure injected")

    private fun step(name: String) {
        if (failOn == name) throw failure
    }

    class State(
        val records: Map<String, RecordEntity>,
        val openRecords: Map<String, OpenRecordEntity>,
        val openEvents: List<OpenEventEntity>,
        val marks: Map<Triple<String, String, String>, PlanMarkEntity>,
    )

    fun snapshot() = State(records.toMap(), openRecords.toMap(), openEvents.toList(), marks.toMap())

    fun restore(s: State) {
        records.clear(); records.putAll(s.records)
        openRecords.clear(); openRecords.putAll(s.openRecords)
        openEvents.clear(); openEvents.addAll(s.openEvents)
        marks.clear(); marks.putAll(s.marks)
    }

    override suspend fun upsertRecord(record: RecordEntity) {
        step("upsertRecord"); records[record.id] = record
    }

    override suspend fun record(id: String): RecordEntity? = records[id]

    override suspend fun headers(): List<RecordHeaderRow> =
        records.values.sortedWith(compareByDescending<RecordEntity> { it.startedAt }.thenBy { it.id }).map {
            RecordHeaderRow(it.id, it.kind, it.startedAt, it.startedZone, it.endedAt, it.endedZone, it.closeReason)
        }

    override suspend fun recordsInRange(fromEpoch: Long, toEpoch: Long): List<RecordEntity> =
        records.values.filter { it.startedAt in fromEpoch until toEpoch }
            .sortedWith(compareBy<RecordEntity> { it.startedAt }.thenBy { it.id })

    override suspend fun idsStartedBefore(cutoffEpoch: Long): List<String> =
        records.values.filter { it.startedAt < cutoffEpoch }.map { it.id }

    override suspend fun deleteRecord(id: String): Int {
        step("deleteRecord"); return if (records.remove(id) != null) 1 else 0
    }

    override suspend fun deleteAllRecords() {
        step("deleteAllRecords"); records.clear()
    }

    override suspend fun insertOpenRecord(header: OpenRecordEntity) {
        step("insertOpenRecord"); openRecords[header.id] = header
    }

    override suspend fun openRecord(id: String): OpenRecordEntity? = openRecords[id]

    override suspend fun openRecords(): List<OpenRecordEntity> =
        openRecords.values.sortedWith(compareBy<OpenRecordEntity> { it.startedAt }.thenBy { it.id })

    override suspend fun deleteOpenRecord(id: String) {
        step("deleteOpenRecord"); openRecords.remove(id)
    }

    override suspend fun deleteAllOpenRecords() {
        step("deleteAllOpenRecords"); openRecords.clear()
    }

    override suspend fun insertOpenEvent(event: OpenEventEntity) {
        step("insertOpenEvent")
        check(openEvents.none { it.recordId == event.recordId && it.seq == event.seq }) { "primary key conflict" }
        openEvents += event
    }

    override suspend fun lastSeq(recordId: String): Long? = openEvents.filter { it.recordId == recordId }.maxOfOrNull { it.seq }

    override suspend fun openEvents(recordId: String): List<OpenEventEntity> =
        openEvents.filter { it.recordId == recordId }.sortedBy { it.seq }

    override suspend fun deleteOpenEvents(recordId: String) {
        step("deleteOpenEvents"); openEvents.removeAll { it.recordId == recordId }
    }

    override suspend fun deleteAllOpenEvents() {
        step("deleteAllOpenEvents"); openEvents.clear()
    }

    override suspend fun insertPlanMarks(marks: List<PlanMarkEntity>) {
        step("insertPlanMarks")
        marks.forEach { this.marks[Triple(it.recordId, it.recommendationId, it.mark)] = it }
    }

    override suspend fun planMarks(recordId: String): List<PlanMarkEntity> =
        marks.values.filter { it.recordId == recordId }
            .sortedWith(compareBy<PlanMarkEntity> { it.markedAt }.thenBy { it.recommendationId }.thenBy { it.mark })

    override suspend fun planMarksSince(sinceEpoch: Long): List<PlanMarkEntity> =
        marks.values.filter { it.markedAt >= sinceEpoch }
            .sortedWith(compareBy<PlanMarkEntity> { it.markedAt }.thenBy { it.recordId }.thenBy { it.recommendationId }.thenBy { it.mark })

    override suspend fun deletePlanMarks(recordId: String) {
        step("deletePlanMarks"); marks.keys.removeAll { it.first == recordId }
    }

    override suspend fun deleteAllPlanMarks() {
        step("deleteAllPlanMarks"); marks.clear()
    }
}

/** Транзакции над [FakeRecordDao]: снимок на входе во внешнюю транзакцию, откат при исключении. */
class FakeTransactions(private val dao: FakeRecordDao) : TransactionRunner {
    private var depth = 0

    override suspend fun <T> inTransaction(block: suspend () -> T): T {
        val snapshot = if (depth == 0) dao.snapshot() else null
        depth++
        try {
            return block()
        } catch (e: Throwable) {
            snapshot?.let(dao::restore)
            throw e
        } finally {
            depth--
        }
    }
}

/** Шифр-обёртка: [failEncrypt]/[failDecrypt] бросают заданное исключение; [encrypted] — всё, что шифровалось. */
class ControlledCipher(private val delegate: RecordCipher) : RecordCipher {
    var failEncrypt: Exception? = null
    var failDecrypt: Exception? = null
    val encrypted = mutableListOf<ByteArray>()

    override fun encrypt(plain: ByteArray): Sealed {
        failEncrypt?.let { throw it }
        encrypted += plain
        return delegate.encrypt(plain)
    }

    override fun decrypt(sealed: Sealed): ByteArray {
        failDecrypt?.let { throw it }
        return delegate.decrypt(sealed)
    }
}
