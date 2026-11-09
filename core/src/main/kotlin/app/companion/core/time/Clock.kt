package app.companion.core.time

import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** Источник текущего времени. В тестах подменяется FakeClock. */
interface Clock {
    fun now(): Instant
    fun zone(): ZoneId

    /** Текущий момент как [Timestamp] с точностью до секунды и часовым поясом (14.4). */
    fun timestamp(): Timestamp = Timestamp.of(now(), zone())

    companion object {
        /** Системные часы и системный часовой пояс. */
        val System: Clock = object : Clock {
            override fun now(): Instant = Instant.now()
            override fun zone(): ZoneId = ZoneId.systemDefault()
        }
    }
}

/** Момент времени: секунды эпохи (точность 1 с) и идентификатор часового пояса (14.4). */
@Serializable
data class Timestamp(val epochSeconds: Long, val zoneId: String) {
    fun toInstant(): Instant = Instant.ofEpochSecond(epochSeconds)
    fun zone(): ZoneId = ZoneId.of(zoneId)

    companion object {
        fun of(instant: Instant, zone: ZoneId): Timestamp = Timestamp(instant.epochSecond, zone.id)
    }
}
