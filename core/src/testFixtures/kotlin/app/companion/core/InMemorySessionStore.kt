package app.companion.core

import app.companion.core.record.OpenRecordHeader
import app.companion.core.record.RecordAssembler
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.SaveResult
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionStore
import app.companion.core.record.StorageFailure
import app.companion.core.record.header
import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [SessionStore] в памяти с инъекцией сбоев. Каждая операция меняет состояние целиком или не меняет совсем,
 * как транзакция в `EncryptedSessionStore`.
 */
class InMemorySessionStore : SessionStore {
    private val mutex = Mutex()
    private val records = LinkedHashMap<RecordId, SessionRecord>()
    private val journals = LinkedHashMap<RecordId, Pair<OpenRecordHeader, List<RecordEvent>>>()
    private val failures = ArrayDeque<StorageFailure>()

    /** Сбой, который возвращают все попытки [upsert] после исчерпания очереди; `null` — без сбоя. */
    var failAlways: StorageFailure? = null

    /** Если `true`, [beginJournal] и [journal] бросают исключение. */
    var failJournal: Boolean = false

    /** Число вызовов [upsert], включая неудачные. */
    var upsertAttempts: Int = 0
        private set

    /** Следующие [count] вызовов [upsert] вернут [cause]. */
    fun failNext(count: Int, cause: StorageFailure = StorageFailure.IO) {
        repeat(count) { failures.addLast(cause) }
    }

    /** Снимок сохранённых записей. */
    fun snapshot(): Map<RecordId, SessionRecord> = synchronized(records) { records.toMap() }

    /** Открытые журналы: заголовок и события по порядку добавления. */
    fun openJournals(): Map<RecordId, Pair<OpenRecordHeader, List<RecordEvent>>> = synchronized(records) { journals.toMap() }

    override suspend fun upsert(record: SessionRecord): SaveResult = mutex.withLock {
        upsertAttempts++
        val failure = failures.removeFirstOrNull() ?: failAlways
        if (failure != null) return@withLock SaveResult.Failed(failure)
        synchronized(records) {
            records[record.id] = record
            if (record.endedAt != null) journals.remove(record.id)
        }
        SaveResult.Saved
    }

    override suspend fun beginJournal(header: OpenRecordHeader) = mutex.withLock {
        if (failJournal) throw IllegalStateException("journal failure injected")
        synchronized(records) { journals[header.id] = header to emptyList() }
    }

    override suspend fun journal(event: RecordEvent, recordId: RecordId) = mutex.withLock {
        if (failJournal) throw IllegalStateException("journal failure injected")
        synchronized(records) {
            val (header, events) = journals[recordId] ?: return@withLock
            journals[recordId] = header to (events + event)
        }
    }

    override suspend fun closeOpenRecordsAfterCrash(now: Instant): List<RecordId> = mutex.withLock {
        synchronized(records) {
            val recovered = journals.values.map { (header, events) -> RecordAssembler.recover(header, events) }
            recovered.forEach { records[it.id] = it }
            journals.clear()
            recovered.map { it.id }
        }
    }

    override suspend fun list(): List<RecordHeader> = mutex.withLock {
        synchronized(records) { records.values.sortedByDescending { it.startedAt.epochSeconds }.map { it.header() } }
    }

    override suspend fun get(id: RecordId): SessionRecord? = mutex.withLock { synchronized(records) { records[id] } }

    override suspend fun delete(id: RecordId) = mutex.withLock {
        synchronized(records) {
            records.remove(id)
            journals.remove(id)
        }
        Unit
    }

    override suspend fun deleteAll() = mutex.withLock {
        synchronized(records) {
            records.clear()
            journals.clear()
        }
    }

    override suspend fun deleteOlderThan(cutoff: Instant): Int = mutex.withLock {
        synchronized(records) {
            val old = records.values.filter { it.startedAt.toInstant().isBefore(cutoff) }.map { it.id }
            old.forEach { records.remove(it) }
            old.size
        }
    }

    override suspend fun range(from: Instant, to: Instant): List<SessionRecord> = mutex.withLock {
        synchronized(records) {
            records.values.filter {
                val t = it.startedAt.toInstant()
                !t.isBefore(from) && t.isBefore(to)
            }.sortedBy { it.startedAt.epochSeconds }
        }
    }
}
