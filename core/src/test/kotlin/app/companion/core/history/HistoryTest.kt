package app.companion.core.history

import app.companion.core.escalation.ContactRole
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.DialogueTurn
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecommendationRecord
import app.companion.core.record.RecordId
import app.companion.core.record.SessionRecord
import app.companion.core.record.SituationEntry
import app.companion.core.record.Speaker
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TomorrowPlanRecord
import app.companion.core.record.TriggerEntry
import app.companion.core.record.TriggerOutcome
import app.companion.core.record.TurnType
import app.companion.core.retention.RetentionPeriod
import app.companion.core.retention.RetentionPolicy
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZonedDateTime
import java.time.ZoneId

private const val ZONE = "Europe/Kyiv"
private val NOW: Instant = ZonedDateTime.of(2025, 3, 20, 21, 0, 0, 0, ZoneId.of(ZONE)).toInstant() // четверг
private const val DAY = 86_400L

private fun ts(daysAgo: Double): Timestamp = Timestamp(NOW.epochSecond - (daysAgo * DAY).toLong(), ZONE)

private fun trigger(id: String, level: Level, daysAgo: Double) =
    TriggerEntry(ts(daysAgo), id, level, emptyList(), TriggerOutcome.SPOKEN, null, null, null)

private fun active(rid: String, vararg triggers: TriggerEntry, endedDaysAgo: Double? = 0.0) = ActiveSessionRecord(
    RecordId(rid), ts((endedDaysAgo ?: 0.0) + 0.01), endedDaysAgo?.let(::ts), CloseReason.USER_STOP,
    emptyList(), triggers.toList(), emptyList(), emptyList(), emptyList(), 0,
)

private fun evening(rid: String, daysAgo: Double, rating: DayRating, recs: List<RecommendationRecord>, reply: String = "") =
    EveningRecord(
        RecordId(rid), ts(daysAgo), ts(daysAgo - 0.01), CloseReason.DIALOGUE_COMPLETED, rating,
        listOf(DialogueTurn(ts(daysAgo), Speaker.USER, TurnType.USER_REPLY, reply, false, TextSourceEvening.USER)),
        listOf(SituationEntry(ts(daysAgo), reply, "advice", TextSourceEvening.USER)),
        0, 0, emptyList(), emptyList(),
        TomorrowPlanRecord(recs, ContactRole.CURATOR, emptyList(), TextSourceEvening.BASE_MODE), null,
    )

class HistoryTest : StringSpec({
    val analyzer = PatternAnalyzer()
    val builder = HistorySummaryBuilder()

    "pattern flagged at exactly 3 triggers above green in 7 days, not at 2 (20.4)" {
        val records = listOf(
            active("a", trigger("S01", Level.YELLOW, 1.0), trigger("S01", Level.ORANGE, 3.0)),
            active("b", trigger("S01", Level.RED, 6.9), trigger("S02", Level.YELLOW, 1.0), trigger("S02", Level.YELLOW, 2.0)),
            active("c", trigger("S02", Level.YELLOW, 7.5)), // вне 7 дней
        )
        analyzer.patterns(records, NOW) shouldContainExactly listOf(Pattern(ScenarioId("S01"), 3))
    }

    "green scenario is never a pattern (20.4)" {
        val records = listOf(active("a", *Array(5) { trigger("S03", Level.GREEN, it + 0.5) }))
        analyzer.patterns(records, NOW).shouldBeEmpty()
    }

    "stats over last 30 days: counts, day parts, weekdays, rating, done share (20.2)" {
        val local = { daysAgo: Long, hour: Int ->
            val z = NOW.atZone(ZoneId.of(ZONE)).minusDays(daysAgo).withHour(hour)
            TriggerEntry(Timestamp(z.toEpochSecond(), ZONE), "S01", Level.YELLOW, emptyList(), TriggerOutcome.SPOKEN, null, null, null)
        }
        val records: List<SessionRecord> = listOf(
            ActiveSessionRecord(
                RecordId("a"), ts(1.0), ts(0.5), CloseReason.USER_STOP, emptyList(),
                listOf(local(0, 3), local(0, 9), local(1, 15), local(1, 20), trigger("S02", Level.RED, 31.0)),
                emptyList(), emptyList(), emptyList(), 0,
            ),
            evening("e1", 2.0, DayRating.Value(4), listOf(RecommendationRecord("r1", "t", null, ts(1.0)), RecommendationRecord("r2", "t", null, null))),
            evening("e2", 3.0, DayRating.Value(2), emptyList()),
            evening("e3", 4.0, DayRating.NotSet, emptyList()),
            evening("old", 40.0, DayRating.Value(1), listOf(RecommendationRecord("r3", "t", null, null))),
        )
        val s = analyzer.stats(records, NOW)
        s.perScenario shouldBe mapOf(ScenarioId("S01") to 4)
        s.perDayPart shouldBe mapOf(DayPart.NIGHT to 1, DayPart.MORNING to 1, DayPart.AFTERNOON to 1, DayPart.EVENING to 1)
        s.perWeekday shouldBe mapOf(DayOfWeek.THURSDAY to 2, DayOfWeek.WEDNESDAY to 2)
        s.averageRating shouldBe 3.0
        s.recommendationsDoneShare shouldBe 0.5
    }

    "summary is at most 2000 chars and has no user reply text (20.3)" {
        val secret = "my private words about yesterday"
        val records = listOf(
            active("a", *Array(300) { trigger("S%03d".format(it + 100), Level.YELLOW, 1.0) }),
            evening("e", 1.0, DayRating.Value(3), emptyList(), reply = secret),
        )
        val text = builder.build(analyzer.stats(records, NOW), analyzer.patterns(records, NOW), null, Language.RU)
        text.length shouldBeLessThanOrEqual HistorySummaryBuilder.MAX_LENGTH
        text shouldNotContain secret
        text shouldContain "Average day rating (30 days): 3.0"
    }

    "same records in any order give the same patterns and summary (20.5)" {
        val records = listOf(
            active("a", trigger("S01", Level.YELLOW, 1.0), trigger("S02", Level.RED, 2.0)),
            active("b", trigger("S02", Level.RED, 3.0), trigger("S02", Level.RED, 4.0), trigger("S01", Level.YELLOW, 5.0)),
            active("c", trigger("S01", Level.ORANGE, 6.0)),
            evening("e", 1.0, DayRating.Value(5), listOf(RecommendationRecord("r", "t", null, null))),
        )
        val summary = { rs: List<SessionRecord> ->
            builder.build(analyzer.stats(rs, NOW), analyzer.patterns(rs, NOW), null, Language.EN)
        }
        analyzer.patterns(records.reversed(), NOW) shouldBe analyzer.patterns(records, NOW)
        summary(records.reversed()) shouldBe summary(records)
        summary(listOf(records[2], records[0], records[3], records[1])) shouldBe summary(records)
    }

    "retention cutoffs 7/30/90/none by session end (15.8)" {
        val records = listOf(
            active("d6", endedDaysAgo = 6.0),
            active("d8", endedDaysAgo = 8.0),
            active("d31", endedDaysAgo = 31.0),
            active("d91", endedDaysAgo = 91.0),
            active("open", endedDaysAgo = null).copy(endedAt = null),
        )
        val ids = { p: RetentionPeriod -> RetentionPolicy.toDelete(records, p, NOW).map { it.value } }
        ids(RetentionPeriod.DAYS_7) shouldContainExactly listOf("d31", "d8", "d91")
        ids(RetentionPeriod.DAYS_30) shouldContainExactly listOf("d31", "d91")
        ids(RetentionPeriod.DAYS_90) shouldContainExactly listOf("d91")
        ids(RetentionPeriod.NONE).shouldBeEmpty()
        RetentionPolicy.cutoff(RetentionPeriod.NONE, NOW) shouldBe null
    }

    "deleted records do not take part in analysis (20.6)" {
        val records = listOf(
            active("old", trigger("S01", Level.RED, 9.0), trigger("S01", Level.RED, 9.0), trigger("S01", Level.RED, 9.0), endedDaysAgo = 8.0),
            active("new", trigger("S02", Level.RED, 1.0), endedDaysAgo = 1.0),
        )
        val kept = RetentionPolicy.retained(records, RetentionPeriod.DAYS_7, NOW)
        kept.map { it.id.value } shouldContainExactly listOf("new")
        analyzer.stats(kept, NOW).perScenario shouldBe mapOf(ScenarioId("S02") to 1)
    }
})
