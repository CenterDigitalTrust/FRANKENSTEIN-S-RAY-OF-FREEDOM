package app.companion.core.record

import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifyStatus
import app.companion.core.filter.TextType
import app.companion.core.model.Level
import app.companion.core.risk.SuppressionReason
import app.companion.core.risk.TextSource
import app.companion.core.signing.SignedSummary
import app.companion.core.speech.DeliveryMode
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

private fun ts(s: Long, zone: String = "Europe/Kyiv") = Timestamp(1_704_103_530L + s, zone)

private val active = ActiveSessionRecord(
    id = RecordId("11111111-1111-1111-1111-111111111111"),
    startedAt = ts(0),
    endedAt = ts(3600),
    closeReason = CloseReason.USER_STOP,
    pauses = listOf(
        PausePeriod(ts(100), ts(200), PauseExit.RESUME_PRESSED),
        PausePeriod(ts(300), ts(1200), PauseExit.TIMER_EXPIRED),
    ),
    triggers = listOf(
        TriggerEntry(ts(50), "S01", Level.YELLOW, listOf("bar"), TriggerOutcome.SPOKEN, "Похоже, тут непросто.", TextSource.LLM, null),
        TriggerEntry(ts(60), "S01", Level.YELLOW, listOf("bar"), TriggerOutcome.SUPPRESSED, null, null, SuppressionReason.SCENARIO_REPEAT, true),
        TriggerEntry(
            ts(70), "S02", Level.YELLOW, listOf("bar"), TriggerOutcome.SPOKEN, "Похоже, стоит сделать паузу.", TextSource.STATIC, null,
            delivery = DeliveryMode.SILENT_NOTIFICATION,
        ),
    ),
    agenda = listOf(AgendaEntry("S01", Level.YELLOW, ts(50), success = true)),
    replacements = listOf(ReplacementEvent(ts(50), TextType.PROMPT, "LEGAL_GUARANTEE")),
    escalations = listOf(
        EscalationEvent(ts(70), Level.RED, "S11", listOf(ContactRole.CURATOR, ContactRole.HELPLINE), listOf(ContactRole.HELPLINE), CuratorNotifyStatus.NOT_ENABLED),
    ),
    positiveCount = 2,
)

private val plan = TomorrowPlanRecord(
    recommendations = listOf(RecommendationRecord("r1", "Выйти на прогулку.", null, ts(90, "UTC"))),
    callRole = ContactRole.TRUSTED_PERSON,
    avoid = listOf("бар"),
    source = TextSourceEvening.BASE_MODE,
)

private val evening = EveningRecord(
    id = RecordId("22222222-2222-2222-2222-222222222222"),
    startedAt = ts(0),
    endedAt = ts(900),
    closeReason = CloseReason.DIALOGUE_COMPLETED,
    rating = DayRating.Value(4),
    turns = listOf(
        DialogueTurn(ts(10), Speaker.AGENT, TurnType.QUESTION, "Как прошёл день?", skipped = false, TextSourceEvening.LLM),
        DialogueTurn(ts(20), Speaker.USER, TurnType.USER_REPLY, null, skipped = true, TextSourceEvening.USER),
    ),
    situations = listOf(SituationEntry(ts(30), "Встреча", "Позвонить другу", TextSourceEvening.LLM)),
    positiveCount = 4,
    remarkCount = 1,
    replacements = emptyList(),
    escalations = emptyList(),
    plan = plan,
    summary = DaySummaryRecord(
        DaySummary(DayRating.NotSet, listOf("работа"), emptyList(), plan),
        SignedSummary("ab12", "c2ln", ts(880)),
        unsigned = false,
    ),
)

class RecordCodecTest : StringSpec({
    "active and evening records round-trip with order and zones" {
        RecordCodec.decode(RecordCodec.encode(active)) shouldBe active
        RecordCodec.decode(RecordCodec.encode(evening)) shouldBe evening
        RecordCodec.decode(RecordCodec.encode(evening.copy(endedAt = null, summary = null))) shouldBe
            evening.copy(endedAt = null, summary = null)
    }

    "record saved before the delivery field decodes with delivery = null" {
        val old = """
            {"kind":"active","id":"33333333-3333-3333-3333-333333333333",
             "startedAt":{"epochSeconds":1704103530,"zoneId":"Europe/Kyiv"},
             "endedAt":{"epochSeconds":1704107130,"zoneId":"Europe/Kyiv"},
             "closeReason":"USER_STOP","pauses":[],
             "triggers":[{"at":{"epochSeconds":1704103580,"zoneId":"Europe/Kyiv"},"scenarioId":"S01","level":"YELLOW",
               "signLabels":["bar"],"outcome":"SPOKEN","promptText":"Похоже, тут непросто.","source":"LLM",
               "suppression":null,"dismissedByUser":false}],
             "agenda":[],"replacements":[],"escalations":[],"positiveCount":0}
        """.trimIndent()
        val record = RecordCodec.decode(old.toByteArray(Charsets.UTF_8)).shouldBeInstanceOf<ActiveSessionRecord>()
        record.triggers.single() shouldBe
            TriggerEntry(ts(50), "S01", Level.YELLOW, listOf("bar"), TriggerOutcome.SPOKEN, "Похоже, тут непросто.", TextSource.LLM, null)
        record.triggers.single().delivery shouldBe null
        RecordInvariants.violations(record).shouldBeEmpty()
    }

    "record events round-trip" {
        val events = listOf(
            RecordEvent.PauseStarted(ts(1)),
            RecordEvent.PauseEnded(ts(2), PauseExit.STOPPED),
            RecordEvent.Trigger(active.triggers[0]),
            RecordEvent.Rating(ts(3), DayRating.NotSet),
            RecordEvent.RecommendationMarked(ts(4), "r1", RecommendationMark.DONE),
        )
        events.forEach { RecordCodec.decodeEvent(RecordCodec.encodeEvent(it)) shouldBe it }
    }

    "valid sample records have no violations" {
        RecordInvariants.violations(active).shouldBeEmpty()
        RecordInvariants.violations(evening).shouldBeEmpty()
        RecordInvariants.violations(active.copy(endedAt = null, pauses = active.pauses + PausePeriod(ts(5000), null, null))).shouldBeEmpty()
    }

    "invariant violations are reported" {
        RecordInvariants.violations(active.copy(endedAt = ts(-1), pauses = emptyList())) shouldContainExactly
            listOf(RecordInvariants.START_AFTER_END)
        RecordInvariants.violations(active.copy(pauses = listOf(PausePeriod(ts(100), ts(4000), null)))) shouldContainExactly
            listOf(RecordInvariants.PAUSE_OUTSIDE_SESSION)
        RecordInvariants.violations(active.copy(pauses = listOf(PausePeriod(ts(200), ts(100), null)))) shouldContainExactly
            listOf(RecordInvariants.PAUSE_START_AFTER_END)
        RecordInvariants.violations(
            active.copy(pauses = listOf(PausePeriod(ts(100), ts(300), null), PausePeriod(ts(250), ts(400), null))),
        ) shouldContainExactly listOf(RecordInvariants.PAUSES_OVERLAP)
        RecordInvariants.violations(evening.copy(turns = evening.turns + evening.turns[0].copy(at = ts(901)))) shouldContainExactly
            listOf(RecordInvariants.TURN_OUTSIDE_SESSION)
        RecordInvariants.violations(evening.copy(rating = DayRating.Value(0))) shouldContainExactly
            listOf(RecordInvariants.RATING_OUT_OF_RANGE)
        RecordInvariants.violations(evening.copy(positiveCount = 3)) shouldContainExactly
            listOf(RecordInvariants.POSITIVE_RATIO)
    }
})
