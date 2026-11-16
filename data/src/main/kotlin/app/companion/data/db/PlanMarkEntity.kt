package app.companion.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * Отметка Рекомендации Плана_на_завтра «не подходит» или «выполнено» с датой и временем (13.6, 13.7).
 * Индекс по времени нужен для исключения «не подходит» на 168 часов без расшифровки записей.
 * Текст Рекомендации здесь не хранится: он внутри шифротекста записи вечера.
 * Таблица выводится из плана в записи и перезаписывается в той же транзакции, что и запись.
 */
@Entity(
    tableName = "plan_marks",
    primaryKeys = ["record_id", "recommendation_id", "mark"],
    indices = [Index("marked_at")],
)
class PlanMarkEntity(
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "recommendation_id") val recommendationId: String,
    /** `RecommendationMark.name`. */
    val mark: String,
    @ColumnInfo(name = "marked_at") val markedAt: Long,
    @ColumnInfo(name = "marked_zone") val markedZone: String,
)
