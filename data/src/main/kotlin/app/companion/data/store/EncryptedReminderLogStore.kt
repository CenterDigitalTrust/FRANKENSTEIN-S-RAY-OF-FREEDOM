package app.companion.data.store

import app.companion.core.crypto.RecordCipher
import app.companion.core.crypto.RecordCipherException
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderLog
import app.companion.core.reminder.ReminderLogStore
import app.companion.data.db.CompanionDatabase
import app.companion.data.db.ReminderClaimEntity
import app.companion.data.db.ReminderDao
import app.companion.data.db.ReminderLogEntity
import app.companion.data.db.RoomTransactionRunner
import app.companion.data.db.TransactionRunner
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * [ReminderLogStore] на Room (12.21). Журнал суток — шифротекст [cipher] (на устройстве `KeystoreAesCipher`
 * с ключом `companion_records_aes`); открыты только сутки и часовой пояс. Журнал хранится отдельно от
 * Записей_сессий, удаляется по сроку хранения (15.8) и при «Удалить все данные» (15.6).
 *
 * [claimShow] — одна вставка `INSERT OR IGNORE` в `reminder_claims`, атомарная на уровне SQLite, поэтому
 * из двух одновременных источников показ получает ровно один (12.25). Ошибки хранилища пробрасываются:
 * `ReminderController` в этом случае показывает напоминание по состоянию в памяти.
 *
 * [get] пробрасывает `KeyUnavailableException`, если ключ недоступен, и [RecordCipherException], если
 * шифротекст изменён или относится к другим суткам.
 */
class EncryptedReminderLogStore(
    private val dao: ReminderDao,
    private val cipher: RecordCipher,
    private val transactions: TransactionRunner,
    private val io: CoroutineContext = Dispatchers.IO,
) : ReminderLogStore {

    constructor(db: CompanionDatabase, cipher: RecordCipher) :
        this(db.reminderDao(), cipher, RoomTransactionRunner(db))

    override suspend fun claimShow(key: ReminderKey): Boolean = withContext(io) {
        dao.insertClaim(ReminderClaimEntity(ReminderLogColumns.dayKey(key.day), key.ordinal)) != NOT_INSERTED
    }

    override suspend fun get(day: LocalDate): ReminderLog? = withContext(io) {
        dao.log(ReminderLogColumns.dayKey(day))?.let { ReminderLogColumns.unseal(it, cipher) }
    }

    override suspend fun upsert(log: ReminderLog) = withContext(io) {
        // Шифрование до обращения к базе: при ошибке ключа строка не меняется.
        dao.upsertLog(ReminderLogColumns.seal(log, cipher))
    }

    override suspend fun deleteOlderThan(cutoff: LocalDate): Int = withContext(io) {
        val cutoffDay = ReminderLogColumns.dayKey(cutoff)
        transactions.inTransaction {
            val deleted = dao.deleteLogsBefore(cutoffDay)
            dao.deleteClaimsBefore(cutoffDay)
            deleted
        }
    }

    override suspend fun deleteAll() = withContext(io) {
        transactions.inTransaction {
            dao.deleteAllLogs()
            dao.deleteAllClaims()
        }
    }

    private companion object {
        /** Результат `INSERT OR IGNORE`, когда строка с таким ключом уже есть. */
        const val NOT_INSERTED = -1L
    }
}

/** Преобразование [ReminderLog] в строку `reminder_logs` и обратно. */
internal object ReminderLogColumns {
    private val json = Json { ignoreUnknownKeys = true }

    /** Ключ суток в колонке `day`: ISO-8601 `yyyy-MM-dd`, порядок строк совпадает с порядком дат. */
    fun dayKey(day: LocalDate): String = DateTimeFormatter.ISO_LOCAL_DATE.format(day)

    fun encode(log: ReminderLog): ByteArray = json.encodeToString(ReminderLog.serializer(), log).toByteArray(Charsets.UTF_8)

    fun decode(bytes: ByteArray): ReminderLog = json.decodeFromString(ReminderLog.serializer(), bytes.toString(Charsets.UTF_8))

    fun seal(log: ReminderLog, cipher: RecordCipher): ReminderLogEntity {
        val (iv, payload) = SealedColumns.split(cipher.encrypt(encode(log)))
        return ReminderLogEntity(day = dayKey(log.day), zoneId = log.zoneId, iv = iv, payload = payload)
    }

    /**
     * @throws RecordCipherException если шифротекст изменён или журнал внутри относится к другим суткам
     * (например, строку подменили шифротекстом другой строки).
     */
    fun unseal(entity: ReminderLogEntity, cipher: RecordCipher): ReminderLog {
        val plain = cipher.decrypt(SealedColumns.join(entity.iv, entity.payload))
        val log = try {
            decode(plain)
        } catch (e: RuntimeException) {
            // Расшифровалось, но это не журнал (например, шифротекст Записи_сессии): JSON, дата или поле.
            throw RecordCipherException("reminder log payload is not a reminder log", e)
        }
        if (dayKey(log.day) != entity.day) throw RecordCipherException("reminder log day mismatch")
        return log
    }
}
