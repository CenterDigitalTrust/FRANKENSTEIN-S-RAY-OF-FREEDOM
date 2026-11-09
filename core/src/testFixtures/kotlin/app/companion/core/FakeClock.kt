package app.companion.core

import app.companion.core.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Управляемые часы для тестов: время меняется только через [set] и [advance]. */
class FakeClock(
    private var current: Instant = Instant.parse("2024-01-01T09:00:00Z"),
    private var currentZone: ZoneId = ZoneId.of("Europe/Kyiv"),
) : Clock {
    override fun now(): Instant = current
    override fun zone(): ZoneId = currentZone

    fun set(instant: Instant) {
        current = instant
    }

    fun setZone(zone: ZoneId) {
        currentZone = zone
    }

    fun advance(duration: Duration) {
        current = current.plus(duration)
    }

    fun advanceSeconds(seconds: Long) = advance(Duration.ofSeconds(seconds))
}
