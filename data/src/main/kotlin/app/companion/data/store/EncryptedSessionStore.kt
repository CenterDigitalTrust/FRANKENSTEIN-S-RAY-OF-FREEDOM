package app.companion.data.store

import app.companion.core.crypto.RecordCipher
import app.companion.core.record.CloseReason
import app.companion.core.record.EveningRecord
import app.companion.core.record.OpenRecordHeader
import app.companion.core.record.RecommendationMark
import app.companion.core.record.RecordAssembler
import app.companion.core.record.RecordCodec
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SaveResult
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionStore
import app.companion.core.record.kind
import app.companion.core.time.Timestamp
import app.companion.data.db.CompanionDatabase
import app.companion.data.db.PlanMarkEntity
import app.companion.data.db.RecordDao
import app.companion.data.db.RecordEntity
import app.companion.data.db.RecordHeaderRow
import app.companion.data.db.RoomTransactionRunner
import app.companion.data.db.TransactionRunner
import java.time.Instant
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Отметка Рекомендации с датой и временем (13.6, 13.7). */
data class PlanMark(
    val recordId: RecordId,
    val recommendationId: String,
    val mark: RecommendationMark,
    val at: Timestamp,
)

/**
 * [SessionStore] на Room (15.1). Открыты только служебные колонки, содержимое записи — шифротекст
 * [cipher] (на устройстве `KeystoreAesCipher`). Шифрование выполняется до транзакции; запись, её отметки
 * плана и удаление журнала закрытой записи идут одной транзакцией, поэтому частичных записей нет (14.9, 15.12).
 *
 * Чтение ([get], [range]) пробрасывает `KeyUnavailableException`, если ключ недоступен (экран 15.11).
 */
class EncryptedSessionStore(
    private val dao: RecordDao,
    private val cipher: RecordCipher,
    private val transactions: TransactionRunner,
    private val io: CoroutineContext = Dispatchers.IO,
) : SessionStore {

    constructor(db: CompanionDatabase, cipher: RecordCipher) :
        this(db.recordDao(), cipher, RoomTransactionRunner(db))

    private val journal = OpenRecordJournal(dao, cipher, transactions)

    /** Последовательность операций записи; чтение-изменение-запись отметок не теряет изменений. */
    private val writes = Mutex()

    override suspend fun upsert(record: SessionRecord): SaveResult = withContext(io) {
        writes.withLock { saving { write(record, seal(record)) } }
    }

    override suspend fun beginJournal(header: OpenRecordHeader) = withContext(io) {
        writes.withLock { journal.begin(header) }
    }

    override suspend fun journal(event: RecordEvent, recordId: RecordId) = withContext(io) {
        writes.withLock { journal.append(recordId, event) }
        Unit
    }

    override suspend fun closeOpenRecordsAfterCrash(now: Instant): List<RecordId> = withContext(io) {
        writes.withLock {
            journal.headers().mapNotNull { header -> recover(header) }
        }
    }

    /** Восстанавливает одну запись. При ошибке (например, ключ недоступен) журнал остаётся, возвращается null. */
    private suspend fun recover(header: OpenRecordHeader): RecordId? = try {
        val existing = dao.record(header.id.value)
        if (existing?.endedAt != null) {
            // Запись уже закрыта: журнал устарел.
            transactions.inTransaction { journal.remove(header.id.value) }
            null
        } else {
            val record = RecordAssembler.recover(header, journal.events(header.id))
            write(record, seal(record))
            record.id
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    override suspend fun list(): List<RecordHeader> = withContext(io) { dao.headers().map(::headerOf) }

    override suspend fun get(id: RecordId): SessionRecord? = withContext(io) { dao.record(id.value)?.let(::unseal) }

    override suspend fun delete(id: RecordId) = withContext(io) {
        writes.withLock {
            transactions.inTransaction {
                dao.deleteRecord(id.value)
                dao.deletePlanMarks(id.value)
                journal.remove(id.value)
            }
        }
    }

    override suspend fun deleteAll() = withContext(io) {
        writes.withLock {
            transactions.inTransaction {
                dao.deleteAllRecords()
                dao.deleteAllPlanMarks()
                journal.clear()
            }
        }
    }

    override suspend fun deleteOlderThan(cutoff: Instant): Int = withContext(io) {
        writes.withLock {
            transactions.inTransaction {
                val ids = dao.idsStartedBefore(ceilSeconds(cutoff))
                ids.sumOf { id ->
                    dao.deletePlanMarks(id)
                    dao.deleteRecord(id)
                }
            }
        }
    }

    override suspend fun range(from: Instant, to: Instant): List<SessionRecord> = withContext(io) {
        dao.recordsInRange(ceilSeconds(from), ceilSeconds(to)).map(::unseal)
    }

    /**
     * Отмечает Рекомендацию записи вечера [recordId] (13.6, 13.7): отметка с временем [at] попадает в
     * зашифрованную запись и в таблицу отметок одной транзакцией. Повторная отметка заменяет время.
     * [SaveResult.Invalid] с [RECORD_MISSING] или [RECOMMENDATION_MISSING], если отмечать нечего.
     */
    suspend fun markRecommendation(
        recordId: RecordId,
        recommendationId: String,
        mark: RecommendationMark,
        at: Timestamp,
    ): SaveResult = withContext(io) {
        writes.withLock {
            saving {
                val record = dao.record(recordId.value)?.let(::unseal) as? EveningRecord
                    ?: return@saving SaveResult.Invalid(listOf(RECORD_MISSING))
                if (record.plan?.recommendations?.any { it.id == recommendationId } != true) {
                    return@saving SaveResult.Invalid(listOf(RECOMMENDATION_MISSING))
                }
                val updated = RecordAssembler.apply(record, RecordEvent.RecommendationMarked(at, recommendationId, mark))
                write(updated, seal(updated))
            }
        }
    }

    /** Отметки Рекомендаций записи по времени отметки. */
    suspend fun planMarks(recordId: RecordId): List<PlanMark> =
        withContext(io) { dao.planMarks(recordId.value).map(::markOf) }

    /** Отметки, сделанные не раньше [since] (например, «не подходит» за последние 168 часов, 13.6). */
    suspend fun planMarksSince(since: Instant): List<PlanMark> =
        withContext(io) { dao.planMarksSince(ceilSeconds(since)).map(::markOf) }

    /** Выполняет сохранение и переводит ошибку в [SaveResult.Failed]. */
    private suspend fun saving(block: suspend () -> SaveResult): SaveResult = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SaveResult.Failed(StorageErrors.failureOf(e))
    }

    /** Одна транзакция: запись, её отметки плана и (для закрытой) удаление журнала. */
    private suspend fun write(record: SessionRecord, entity: RecordEntity): SaveResult {
        transactions.inTransaction {
            dao.upsertRecord(entity)
            if (record is EveningRecord) {
                dao.deletePlanMarks(entity.id)
                dao.insertPlanMarks(marksOf(record))
            }
            if (record.endedAt != null) journal.remove(entity.id)
        }
        return SaveResult.Saved
    }

    private fun seal(record: SessionRecord): RecordEntity {
        val (iv, payload) = SealedColumns.split(cipher.encrypt(RecordCodec.encode(record)))
        return RecordEntity(
            id = record.id.value,
            kind = record.kind.name,
            startedAt = record.startedAt.epochSeconds,
            startedZone = record.startedAt.zoneId,
            endedAt = record.endedAt?.epochSeconds,
            endedZone = record.endedAt?.zoneId,
            status = if (record.endedAt == null) RecordEntity.STATUS_OPEN else RecordEntity.STATUS_CLOSED,
            closeReason = record.closeReason?.name,
            iv = iv,
            payload = payload,
        )
    }

    private fun unseal(entity: RecordEntity): SessionRecord =
        RecordCodec.decode(cipher.decrypt(SealedColumns.join(entity.iv, entity.payload)))

    private fun headerOf(row: RecordHeaderRow) = RecordHeader(
        id = RecordId(row.id),
        kind = RecordKind.valueOf(row.kind),
        startedAt = Timestamp(row.startedAt, row.startedZone),
        endedAt = row.endedAt?.let { Timestamp(it, row.endedZone ?: row.startedZone) },
        closeReason = row.closeReason?.let(CloseReason::valueOf),
    )

    private fun marksOf(record: EveningRecord): List<PlanMarkEntity> =
        record.plan?.recommendations.orEmpty().flatMap { rec ->
            listOfNotNull(
                rec.notSuitableAt?.let { markEntity(record.id, rec.id, RecommendationMark.NOT_SUITABLE, it) },
                rec.doneAt?.let { markEntity(record.id, rec.id, RecommendationMark.DONE, it) },
            )
        }

    private fun markEntity(id: RecordId, recId: String, mark: RecommendationMark, at: Timestamp) =
        PlanMarkEntity(id.value, recId, mark.name, at.epochSeconds, at.zoneId)

    private fun markOf(e: PlanMarkEntity) = PlanMark(
        recordId = RecordId(e.recordId),
        recommendationId = e.recommendationId,
        mark = RecommendationMark.valueOf(e.mark),
        at = Timestamp(e.markedAt, e.markedZone),
    )

    companion object {
        const val RECORD_MISSING = "record_missing"
        const val RECOMMENDATION_MISSING = "recommendation_missing"
    }
}
