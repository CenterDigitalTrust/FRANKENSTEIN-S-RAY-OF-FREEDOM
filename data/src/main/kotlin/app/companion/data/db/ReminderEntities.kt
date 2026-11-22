package app.companion.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Строка таблицы `reminder_logs`: Журнал_напоминаний за сутки (12.21). Открыты только сутки [day]
 * (ISO-8601 `yyyy-MM-dd`, лексикографический порядок совпадает с календарным, поэтому срок хранения
 * считается запросом `day < :cutoff`, 15.8) и часовой пояс. Сам журнал — шифротекст AES-256-GCM тем же
 * ключом `companion_records_aes`, что и Записи_сессий: [iv] (12 байт) и [payload] (шифротекст с тегом).
 */
@Entity(tableName = "reminder_logs")
class ReminderLogEntity(
    @PrimaryKey val day: String,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    val iv: ByteArray,
    val payload: ByteArray,
)

/**
 * Строка таблицы `reminder_claims`: показ [ordinal] (1..3) напоминания суток [day] уже занят (12.25).
 * Открытая таблица без содержимого. Вставка `INSERT OR IGNORE` по первичному ключу (day, ordinal):
 * вставить строку может только первый из источников (AlarmManager или таймер Sensor_Service).
 */
@Entity(tableName = "reminder_claims", primaryKeys = ["day", "ordinal"])
class ReminderClaimEntity(
    val day: String,
    val ordinal: Int,
)
