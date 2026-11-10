package app.companion.core.reminder

import app.companion.core.time.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Журнал_напоминаний за сутки D (12.21). Не входит в Запись_сессии. */
@Serializable
data class ReminderLog(
    @Serializable(with = LocalDateIsoSerializer::class)
    val day: LocalDate,
    val zoneId: String,
    /** Исходное время первого показа. */
    val scheduledAt: Timestamp,
    /** По возрастанию ordinal. */
    val shows: List<ReminderShow> = emptyList(),
    /** 0..2 отложения. */
    val snoozes: List<Timestamp> = emptyList(),
    /** null — сутки ещё не завершены. */
    val outcome: ReminderOutcome? = null,
    val outcomeAt: Timestamp? = null,
    val missReason: MissReason? = null,
)

@Serializable
data class ReminderShow(val ordinal: Int, val at: Timestamp, val snoozeOffered: Boolean)

/** «начат» / «пропущен». */
@Serializable
enum class ReminderOutcome { STARTED, MISSED }

/** Запись, которую [ReminderPolicy.reduce] добавляет в Журнал_напоминаний. */
sealed interface ReminderLogEntry {
    data class Shown(val show: ReminderShow) : ReminderLogEntry
    data class Snoozed(val at: Timestamp) : ReminderLogEntry
    data class Outcome(val outcome: ReminderOutcome, val at: Timestamp, val reason: MissReason?) : ReminderLogEntry
}

object ReminderLogs {
    /** Пустой журнал суток [day] с запланированным первым показом [scheduledAt]. */
    fun create(day: LocalDate, zone: ZoneId, scheduledAt: Instant): ReminderLog =
        ReminderLog(day = day, zoneId = zone.id, scheduledAt = Timestamp.of(scheduledAt, zone))

    /**
     * Применяет запись. Повторный показ того же номера не дублируется, отложений не больше
     * [ReminderPolicy.MAX_SNOOZES], итог записывается один раз: первый итог суток окончательный.
     */
    fun apply(log: ReminderLog, entry: ReminderLogEntry): ReminderLog {
        if (log.outcome != null) return log
        return when (entry) {
            is ReminderLogEntry.Shown ->
                if (log.shows.any { it.ordinal == entry.show.ordinal }) log
                else log.copy(shows = (log.shows + entry.show).sortedBy { it.ordinal })
            is ReminderLogEntry.Snoozed ->
                if (log.snoozes.size >= ReminderPolicy.MAX_SNOOZES) log
                else log.copy(snoozes = log.snoozes + entry.at)
            is ReminderLogEntry.Outcome ->
                log.copy(outcome = entry.outcome, outcomeAt = entry.at, missReason = entry.reason)
        }
    }

    /** Восстанавливает состояние автомата по журналу (после перезапуска процесса). */
    fun stateOf(log: ReminderLog, zone: ZoneId): ReminderState {
        val outcomeAt = log.outcomeAt?.toInstant() ?: log.scheduledAt.toInstant()
        when (log.outcome) {
            ReminderOutcome.STARTED -> return ReminderState.Started(log.day, outcomeAt)
            ReminderOutcome.MISSED ->
                return ReminderState.Missed(log.day, outcomeAt, log.missReason ?: MissReason.NOT_STARTED_BY_DEADLINE)
            null -> Unit
        }
        val last = log.shows.maxByOrNull { it.ordinal }
            ?: return ReminderState.Scheduled(log.day, log.scheduledAt.toInstant())
        return if (log.snoozes.size >= last.ordinal) {
            val pressedAt = log.snoozes[last.ordinal - 1].toInstant()
            ReminderState.Snoozed(log.day, last.ordinal, pressedAt.plus(ReminderPolicy.SNOOZE))
        } else {
            ReminderState.Shown(log.day, last.ordinal, last.at.toInstant(), last.snoozeOffered)
        }
    }
}

/** LocalDate как строка ISO-8601 ("2024-03-31"). */
object LocalDateIsoSerializer : KSerializer<LocalDate> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("app.companion.core.reminder.LocalDate", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}
