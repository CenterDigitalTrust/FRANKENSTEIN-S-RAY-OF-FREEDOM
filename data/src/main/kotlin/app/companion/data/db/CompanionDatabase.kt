package app.companion.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction

/**
 * База Companion в приватной папке приложения (15.1). Исключение из резервного копирования (15.2)
 * задаётся правилами backup в манифесте приложения.
 */
@Database(
    entities = [
        RecordEntity::class,
        OpenRecordEntity::class,
        OpenEventEntity::class,
        PlanMarkEntity::class,
        ReminderLogEntity::class,
        ReminderClaimEntity::class,
    ],
    // Версия 1 до первого выпуска: схема ещё не попадала на устройства, миграций нет.
    version = 1,
    exportSchema = true,
)
abstract class CompanionDatabase : RoomDatabase() {
    abstract fun recordDao(): RecordDao

    abstract fun reminderDao(): ReminderDao

    companion object {
        const val NAME = "companion.db"

        fun create(context: Context): CompanionDatabase =
            Room.databaseBuilder(context.applicationContext, CompanionDatabase::class.java, NAME).build()
    }
}

/** Выполняет блок в одной транзакции: все изменения применяются вместе или откатываются (14.9, 15.12). */
interface TransactionRunner {
    suspend fun <T> inTransaction(block: suspend () -> T): T
}

class RoomTransactionRunner(private val db: RoomDatabase) : TransactionRunner {
    override suspend fun <T> inTransaction(block: suspend () -> T): T = db.withTransaction(block)
}
