package app.companion.data.store

import app.companion.core.crypto.RecordCipher
import app.companion.core.crypto.RecordCipherException
import app.companion.core.record.OpenRecordHeader
import app.companion.core.record.RecordCodec
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.time.Timestamp
import app.companion.data.db.OpenEventEntity
import app.companion.data.db.OpenRecordEntity
import app.companion.data.db.RecordDao
import app.companion.data.db.TransactionRunner

/**
 * Журнал открытых записей (14.10): заголовок (служебные данные) и события, каждое под AES-GCM,
 * добавляются сразу. Шифрование выполняется до транзакции, поэтому ошибка ключа ничего не пишет.
 */
class OpenRecordJournal(
    private val dao: RecordDao,
    private val cipher: RecordCipher,
    private val transactions: TransactionRunner,
) {

    /** Начинает журнал заново: прежние события с тем же id удаляются. */
    suspend fun begin(header: OpenRecordHeader) {
        val entity = OpenRecordEntity(header.id.value, header.kind.name, header.startedAt.epochSeconds, header.startedAt.zoneId)
        transactions.inTransaction {
            dao.deleteOpenEvents(entity.id)
            dao.insertOpenRecord(entity)
        }
    }

    /** Добавляет событие в конец журнала. Возвращает `false`, если журнала с таким id нет. */
    suspend fun append(recordId: RecordId, event: RecordEvent): Boolean {
        val (iv, payload) = SealedColumns.split(cipher.encrypt(RecordCodec.encodeEvent(event)))
        return transactions.inTransaction {
            if (dao.openRecord(recordId.value) == null) return@inTransaction false
            val seq = (dao.lastSeq(recordId.value) ?: 0L) + 1
            dao.insertOpenEvent(OpenEventEntity(recordId.value, seq, iv, payload))
            true
        }
    }

    suspend fun headers(): List<OpenRecordHeader> = dao.openRecords().map {
        OpenRecordHeader(RecordId(it.id), RecordKind.valueOf(it.kind), Timestamp(it.startedAt, it.startedZone))
    }

    /**
     * События журнала по порядку добавления. Событие, которое не расшифровывается или не разбирается,
     * пропускается. Недоступный ключ (`KeyUnavailableException`) пробрасывается: журнал остаётся (15.11).
     */
    suspend fun events(recordId: RecordId): List<RecordEvent> = dao.openEvents(recordId.value).mapNotNull {
        try {
            RecordCodec.decodeEvent(cipher.decrypt(SealedColumns.join(it.iv, it.payload)))
        } catch (e: RecordCipherException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** Удаляет журнал записи. Вызывается внутри транзакции хранилища. */
    internal suspend fun remove(recordId: String) {
        dao.deleteOpenEvents(recordId)
        dao.deleteOpenRecord(recordId)
    }

    /** Удаляет все журналы. Вызывается внутри транзакции хранилища. */
    internal suspend fun clear() {
        dao.deleteAllOpenEvents()
        dao.deleteAllOpenRecords()
    }
}
