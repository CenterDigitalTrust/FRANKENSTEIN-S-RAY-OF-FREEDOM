package app.companion.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/**
 * Доступ к таблицам Записей_сессий. Тонкий слой без логики: порядок операций и транзакции
 * задаёт `EncryptedSessionStore` через [TransactionRunner].
 */
@Dao
interface RecordDao {

    @Upsert
    suspend fun upsertRecord(record: RecordEntity)

    @Query("SELECT * FROM records WHERE id = :id")
    suspend fun record(id: String): RecordEntity?

    @Query(
        "SELECT id, kind, started_at, started_zone, ended_at, ended_zone, close_reason FROM records " +
            "ORDER BY started_at DESC, id ASC",
    )
    suspend fun headers(): List<RecordHeaderRow>

    /** Записи с `fromEpoch <= started_at < toEpoch` по возрастанию времени начала. */
    @Query("SELECT * FROM records WHERE started_at >= :fromEpoch AND started_at < :toEpoch ORDER BY started_at ASC, id ASC")
    suspend fun recordsInRange(fromEpoch: Long, toEpoch: Long): List<RecordEntity>

    @Query("SELECT id FROM records WHERE started_at < :cutoffEpoch")
    suspend fun idsStartedBefore(cutoffEpoch: Long): List<String>

    @Query("DELETE FROM records WHERE id = :id")
    suspend fun deleteRecord(id: String): Int

    @Query("DELETE FROM records")
    suspend fun deleteAllRecords()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOpenRecord(header: OpenRecordEntity)

    @Query("SELECT * FROM open_records WHERE id = :id")
    suspend fun openRecord(id: String): OpenRecordEntity?

    @Query("SELECT * FROM open_records ORDER BY started_at ASC, id ASC")
    suspend fun openRecords(): List<OpenRecordEntity>

    @Query("DELETE FROM open_records WHERE id = :id")
    suspend fun deleteOpenRecord(id: String)

    @Query("DELETE FROM open_records")
    suspend fun deleteAllOpenRecords()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOpenEvent(event: OpenEventEntity)

    @Query("SELECT MAX(seq) FROM open_events WHERE record_id = :recordId")
    suspend fun lastSeq(recordId: String): Long?

    @Query("SELECT * FROM open_events WHERE record_id = :recordId ORDER BY seq ASC")
    suspend fun openEvents(recordId: String): List<OpenEventEntity>

    @Query("DELETE FROM open_events WHERE record_id = :recordId")
    suspend fun deleteOpenEvents(recordId: String)

    @Query("DELETE FROM open_events")
    suspend fun deleteAllOpenEvents()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlanMarks(marks: List<PlanMarkEntity>)

    @Query("SELECT * FROM plan_marks WHERE record_id = :recordId ORDER BY marked_at ASC, recommendation_id ASC, mark ASC")
    suspend fun planMarks(recordId: String): List<PlanMarkEntity>

    @Query(
        "SELECT * FROM plan_marks WHERE marked_at >= :sinceEpoch " +
            "ORDER BY marked_at ASC, record_id ASC, recommendation_id ASC, mark ASC",
    )
    suspend fun planMarksSince(sinceEpoch: Long): List<PlanMarkEntity>

    @Query("DELETE FROM plan_marks WHERE record_id = :recordId")
    suspend fun deletePlanMarks(recordId: String)

    @Query("DELETE FROM plan_marks")
    suspend fun deleteAllPlanMarks()
}
