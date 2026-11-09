package app.companion.core.time

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json

class TimestampTest : StringSpec({
    "timeOfDay uses the timestamp's zone" {
        // 2024-01-01T10:05:30Z
        val epoch = 1_704_103_530L
        Timestamp(epoch, "UTC").timeOfDay() shouldBe "10:05"
        Timestamp(epoch, "Europe/Kyiv").timeOfDay() shouldBe "12:05"
    }

    "timeOfDay is always HH:MM and matches the local clock" {
        val zones = listOf("UTC", "Europe/Kyiv", "America/New_York", "Asia/Kolkata")
        checkAll(Arb.long(0L..4_102_444_800L), Arb.element(zones)) { epoch, zone ->
            val text = Timestamp(epoch, zone).timeOfDay()
            text shouldMatch Regex("""^([01]\d|2[0-3]):[0-5]\d$""")
            val local = ZonedDateTime.ofInstant(Instant.ofEpochSecond(epoch), ZoneId.of(zone))
            text shouldBe "%02d:%02d".format(local.hour, local.minute)
        }
    }

    "Timestamp.of truncates to seconds and keeps zone; JSON round-trips" {
        val ts = Timestamp.of(Instant.ofEpochSecond(100, 999_000_000), ZoneId.of("Europe/Kyiv"))
        ts shouldBe Timestamp(100, "Europe/Kyiv")
        Json.decodeFromString(Timestamp.serializer(), Json.encodeToString(Timestamp.serializer(), ts)) shouldBe ts
    }
})
