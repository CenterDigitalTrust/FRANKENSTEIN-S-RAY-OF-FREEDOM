package app.companion.core.record

/**
 * Журнал `:core`. Принимает только коды и числа, поэтому тексты реплик, Сырые_данные,
 * номера телефонов и API_ключ в журнал попасть не могут (14.5, 15).
 */
interface AppLogger {
    fun info(code: LogCode, vararg numbers: Long)
    fun warn(code: LogCode, vararg numbers: Long)
    fun error(code: LogCode, vararg numbers: Long)

    companion object {
        val None: AppLogger = object : AppLogger {
            override fun info(code: LogCode, vararg numbers: Long) = Unit
            override fun warn(code: LogCode, vararg numbers: Long) = Unit
            override fun error(code: LogCode, vararg numbers: Long) = Unit
        }
    }
}

enum class LogCode {
    RECORD_OPENED,
    RECORD_CLOSED,
    RECORD_SAVED,
    RECORD_SAVE_RETRY,
    RECORD_SAVE_FAILED,
    RECORD_DECODE_FAILED,
    RECORD_INVARIANT_VIOLATION,
    RECORD_CRASH_RECOVERED,
    JOURNAL_WRITE_FAILED,

    /** Сбой Журнала_напоминаний; число — номер операции [app.companion.core.reminder.ReminderController]. */
    REMINDER_STORE_FAILED,

    /** Показ уже занят другим источником (12.25); число — номер показа. */
    REMINDER_DUPLICATE_SUPPRESSED,
}
