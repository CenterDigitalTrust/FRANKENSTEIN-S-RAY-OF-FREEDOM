package app.companion.core.record

import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Ведёт текущую Запись_сессии: события копятся в памяти и сразу пишутся в журнал хранилища (14.10).
 * При закрытии запись собирается [RecordAssembler], проверяется [RecordInvariants] (14.7) и сохраняется
 * с повторами по [RetryPolicy] (14.8, 14.9). Если сохранить не удалось, запись остаётся в [pending]
 * до [retrySave] или [discardPending] (12.16, 15.12).
 */
class SessionRecorder(
    private val store: SessionStore,
    private val clock: Clock,
    private val logger: AppLogger = AppLogger.None,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val sleeper: Sleeper = Sleeper.Coroutine,
    private val newId: () -> RecordId = { RecordId(UUID.randomUUID().toString()) },
) {
    private class Open(val header: OpenRecordHeader, var record: SessionRecord) {
        var latestEventSeconds: Long = Long.MIN_VALUE
    }

    private val mutex = Mutex()
    private var open: Open? = null
    private var unsaved: SessionRecord? = null

    /** Открыта ли сейчас запись. */
    val isOpen: Boolean get() = open != null

    /** Закрытая, но не сохранённая запись. */
    val pending: SessionRecord? get() = unsaved

    /** Открывает новую запись. Предыдущая открытая запись должна быть закрыта. */
    suspend fun open(kind: RecordKind): RecordId = mutex.withLock {
        check(open == null) { "record already open" }
        val header = OpenRecordHeader(newId(), kind, clock.timestamp())
        open = Open(header, RecordAssembler.build(header, emptyList()))
        journalSafely { store.beginJournal(header) }
        logger.info(LogCode.RECORD_OPENED)
        header.id
    }

    /** Добавляет событие в запись в памяти и в журнал. Без открытой записи событие игнорируется. */
    suspend fun append(event: RecordEvent) = mutex.withLock {
        val current = open ?: return@withLock
        current.record = RecordAssembler.apply(current.record, event)
        current.latestEventSeconds = maxOf(current.latestEventSeconds, event.at.epochSeconds)
        journalSafely { store.journal(event, current.header.id) }
    }

    /** Закрывает текущую запись и сохраняет её. Время окончания не раньше последнего события. */
    suspend fun close(reason: CloseReason): SaveResult = mutex.withLock {
        val current = checkNotNull(open) { "no open record" }
        open = null
        val endedAt = endTime(current)
        val closed = RecordAssembler.close(current.record, endedAt, reason)
        logger.info(LogCode.RECORD_CLOSED)
        save(closed)
    }

    /** Повторяет сохранение записи из [pending] (кнопка «Повторить», 12.16). */
    suspend fun retrySave(): SaveResult = mutex.withLock {
        val record = checkNotNull(unsaved) { "nothing to save" }
        save(record)
    }

    /** Пользователь отказался от сохранения: запись удаляется из памяти. */
    suspend fun discardPending() = mutex.withLock { unsaved = null }

    private suspend fun save(record: SessionRecord): SaveResult {
        val violations = RecordInvariants.violations(record)
        val result = if (violations.isNotEmpty()) {
            logger.error(LogCode.RECORD_INVARIANT_VIOLATION, violations.size.toLong())
            SaveResult.Invalid(violations)
        } else {
            store.upsertWithRetry(record, retryPolicy, logger, sleeper)
        }
        unsaved = if (result == SaveResult.Saved) null else record
        return result
    }

    private fun endTime(current: Open): Timestamp {
        val now = clock.timestamp()
        val latest = maxOf(current.latestEventSeconds, current.header.startedAt.epochSeconds)
        return if (latest > now.epochSeconds) Timestamp(latest, now.zoneId) else now
    }

    /** Сбой журнала не прерывает сессию: запись в памяти сохранится при закрытии. */
    private inline fun journalSafely(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(LogCode.JOURNAL_WRITE_FAILED)
        }
    }
}
