package app.companion.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** Доступ к таблицам Журнала_напоминаний. Тонкий слой: транзакции задаёт `EncryptedReminderLogStore`. */
@Dao
interface ReminderDao {

    /** `INSERT OR IGNORE`: rowid новой строки или -1, если показ уже занят (12.25). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertClaim(claim: ReminderClaimEntity): Long

    @Upsert
    suspend fun upsertLog(log: ReminderLogEntity)

    @Query("SELECT * FROM reminder_logs WHERE day = :day")
    suspend fun log(day: String): ReminderLogEntity?

    @Query("DELETE FROM reminder_logs WHERE day < :cutoffDay")
    suspend fun deleteLogsBefore(cutoffDay: String): Int

    @Query("DELETE FROM reminder_claims WHERE day < :cutoffDay")
    suspend fun deleteClaimsBefore(cutoffDay: String): Int

    @Query("DELETE FROM reminder_logs")
    suspend fun deleteAllLogs()

    @Query("DELETE FROM reminder_claims")
    suspend fun deleteAllClaims()
}
