package app.companion.core.record

import app.companion.core.time.Timestamp
import java.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * Хранилище Записей_сессий. Реализации: `EncryptedSessionStore` (`:data`) и `InMemorySessionStore` (test fixtures).
 *
 * Требования к реализации:
 * - [upsert] атомарен: запись сохраняется целиком или не сохраняется совсем, ранее сохранённые записи
 *   не меняются при ошибке (14.9, 15.12). Повторный [upsert] с тем же `id` заменяет запись, а не добавляет вторую (14.1).
 * - Закрытая запись (`endedAt != null`) удаляет журнал своей открытой записи в той же операции.
 * - Журнал открытой записи ([beginJournal], [journal]) хранится отдельно от записей и не виден в [list].
 */
interface SessionStore {
    suspend fun upsert(record: SessionRecord): SaveResult

    /** Начало журнала открытой записи: вид и время начала нужны, чтобы собрать запись после сбоя (14.10). */
    suspend fun beginJournal(header: OpenRecordHeader)

    /** Добавляет событие в журнал открытой записи сразу, без ожидания закрытия (14.10). */
    suspend fun journal(event: RecordEvent, recordId: RecordId)

    /**
     * Собирает открытые записи из журналов, закрывает их с временем окончания = время последнего события
     * и причиной [CloseReason.CRASH_RECOVERED] («прервано системой», 5.5, 14.10), сохраняет и удаляет журналы.
     * [now] — момент запуска; на время окончания не влияет. Возвращает идентификаторы восстановленных записей.
     */
    suspend fun closeOpenRecordsAfterCrash(now: Instant): List<RecordId>

    /** Заголовки по убыванию startedAt (15.4). */
    suspend fun list(): List<RecordHeader>
    suspend fun get(id: RecordId): SessionRecord?
    suspend fun delete(id: RecordId)
    suspend fun deleteAll()

    /** Удаляет записи, начатые раньше [cutoff] (15.8). Возвращает число удалённых. */
    suspend fun deleteOlderThan(cutoff: Instant): Int

    /** Записи, начатые в полуинтервале [from, to). */
    suspend fun range(from: Instant, to: Instant): List<SessionRecord>
}

/** Результат сохранения. [Failed] и [Invalid] UI показывает как «Запись_сессии не сохранена» (14.9, 15.12). */
sealed interface SaveResult {
    data object Saved : SaveResult
    data class Failed(val cause: StorageFailure) : SaveResult

    /** Запись нарушает инварианты 14.7 и не сохранялась. Коды из [RecordInvariants]. */
    data class Invalid(val violations: List<String>) : SaveResult
}

enum class StorageFailure { NO_SPACE, KEY_UNAVAILABLE, IO }

data class RecordHeader(
    val id: RecordId,
    val kind: RecordKind,
    val startedAt: Timestamp,
    val endedAt: Timestamp?,
    val closeReason: CloseReason?,
)

/** Заголовок журнала открытой записи. */
data class OpenRecordHeader(val id: RecordId, val kind: RecordKind, val startedAt: Timestamp)

val SessionRecord.kind: RecordKind
    get() = when (this) {
        is ActiveSessionRecord -> RecordKind.ACTIVE_SESSION
        is EveningRecord -> RecordKind.EVENING
    }

fun SessionRecord.header(): RecordHeader = RecordHeader(id, kind, startedAt, endedAt, closeReason)

/** Политика повторов сохранения (14.9): первая попытка и до [retries] повторов с интервалом [intervalMillis]. */
data class RetryPolicy(val retries: Int = 3, val intervalMillis: Long = 1_000) {
    init {
        require(retries >= 0) { "retries must be >= 0" }
        require(intervalMillis >= 1_000) { "interval must be >= 1 s (14.9)" }
    }
}

/** Ожидание между попытками; в тестах подменяется, чтобы не ждать реальное время. */
fun interface Sleeper {
    suspend fun sleep(millis: Long)

    companion object {
        val Coroutine: Sleeper = Sleeper { kotlinx.coroutines.delay(it) }
    }
}

/**
 * Сохраняет запись с повторами. Исключение из [SessionStore.upsert] считается ошибкой [StorageFailure.IO].
 * Возвращает [SaveResult.Saved] после первой удачной попытки или последнюю ошибку, если все попытки неудачны.
 */
suspend fun SessionStore.upsertWithRetry(
    record: SessionRecord,
    policy: RetryPolicy = RetryPolicy(),
    logger: AppLogger = AppLogger.None,
    sleeper: Sleeper = Sleeper.Coroutine,
): SaveResult {
    var last: SaveResult = SaveResult.Failed(StorageFailure.IO)
    for (attempt in 0..policy.retries) {
        if (attempt > 0) {
            logger.warn(LogCode.RECORD_SAVE_RETRY, attempt.toLong())
            sleeper.sleep(policy.intervalMillis)
        }
        last = try {
            upsert(record)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SaveResult.Failed(StorageFailure.IO)
        }
        if (last == SaveResult.Saved) {
            logger.info(LogCode.RECORD_SAVED, attempt.toLong())
            return last
        }
    }
    logger.error(LogCode.RECORD_SAVE_FAILED, (policy.retries + 1).toLong())
    return last
}
