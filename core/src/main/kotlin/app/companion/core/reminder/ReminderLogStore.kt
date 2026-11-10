package app.companion.core.reminder

import java.time.LocalDate

/** Хранилище Журнала_напоминаний (12.21). Реализация на устройстве — `EncryptedReminderLogStore` в `:data`. */
interface ReminderLogStore {
    /**
     * Атомарно занимает показ [key]: `true` только для первого вызова с этим ключом, все следующие — `false`.
     * Так AlarmManager и таймер Sensor_Service не показывают одно напоминание дважды (12.25).
     */
    suspend fun claimShow(key: ReminderKey): Boolean

    suspend fun get(day: LocalDate): ReminderLog?

    suspend fun upsert(log: ReminderLog)

    /** Удаляет журналы и занятые показы суток раньше [cutoff]; возвращает число удалённых журналов (15.8). */
    suspend fun deleteOlderThan(cutoff: LocalDate): Int

    /** 15.6. */
    suspend fun deleteAll()
}
