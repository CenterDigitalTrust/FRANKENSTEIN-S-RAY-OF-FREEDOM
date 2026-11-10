package app.companion.core

import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderLog
import app.companion.core.reminder.ReminderLogStore
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** [ReminderLogStore] в памяти с инъекцией сбоев. [claimShow] атомарен под общим мьютексом. */
class InMemoryReminderLogStore : ReminderLogStore {
    private val mutex = Mutex()
    private val logs = LinkedHashMap<LocalDate, ReminderLog>()
    private val claimed = LinkedHashSet<ReminderKey>()

    /** Если `true`, все операции бросают исключение. */
    @Volatile var failAll: Boolean = false

    /** Снимок журналов по суткам. */
    suspend fun snapshot(): Map<LocalDate, ReminderLog> = mutex.withLock { logs.toMap() }

    /** Занятые показы. */
    suspend fun claims(): Set<ReminderKey> = mutex.withLock { claimed.toSet() }

    private fun check() {
        if (failAll) throw IllegalStateException("reminder store failure injected")
    }

    override suspend fun claimShow(key: ReminderKey): Boolean = mutex.withLock {
        check()
        claimed.add(key)
    }

    override suspend fun get(day: LocalDate): ReminderLog? = mutex.withLock {
        check()
        logs[day]
    }

    override suspend fun upsert(log: ReminderLog) = mutex.withLock {
        check()
        logs[log.day] = log
    }

    override suspend fun deleteOlderThan(cutoff: LocalDate): Int = mutex.withLock {
        check()
        val old = logs.keys.filter { it.isBefore(cutoff) }
        old.forEach { logs.remove(it) }
        claimed.removeAll { it.day.isBefore(cutoff) }
        old.size
    }

    override suspend fun deleteAll() = mutex.withLock {
        check()
        logs.clear()
        claimed.clear()
    }
}
