package app.companion.core.reminder

import app.companion.core.reminder.ReminderEffect.CancelAlarm
import app.companion.core.reminder.ReminderEffect.CancelNotification
import app.companion.core.reminder.ReminderEffect.Log
import app.companion.core.reminder.ReminderEffect.ScheduleAlarm
import app.companion.core.reminder.ReminderEffect.ShowNotification
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json

/** Прогон событий через автомат с ведением Журнала_напоминаний, как это будет делать ReminderController. */
private class Driver(val day: LocalDate, val zone: ZoneId, time: LocalTime = ReminderPolicy.DEFAULT_TIME) {
    var state: ReminderState
    var log: ReminderLog
    val effects = mutableListOf<ReminderEffect>()

    init {
        val (s, e) = ReminderPolicy.plan(day, time, zone)
        state = s
        effects += e
        log = ReminderLogs.create(day, zone, (s as ReminderState.Scheduled).firstAt)
    }

    fun at(date: LocalDate, h: Int, m: Int): Instant = ZonedDateTime.of(date, LocalTime.of(h, m), zone).toInstant()

    fun send(event: ReminderEvent, now: Instant): List<ReminderEffect> {
        val (s, e) = ReminderPolicy.reduce(state, event, now, zone)
        state = s
        effects += e
        e.filterIsInstance<Log>().forEach { log = ReminderLogs.apply(log, it.entry) }
        return e
    }
}

class ReminderPolicyTest : StringSpec({
    val kyiv = ZoneId.of("Europe/Kyiv")
    val d = LocalDate.of(2024, 6, 10)

    "21:00 → snooze → 22:00 → snooze → 23:00 without snooze → dismiss → «пропущен» (12.19, 12.20, 12.21)" {
        val r = Driver(d, kyiv)
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0)) shouldContain ShowNotification(ReminderKey(d, 1), true)
        r.send(ReminderEvent.Snooze, r.at(d, 21, 0)) shouldContain ScheduleAlarm(ReminderKey(d, 2), r.at(d, 22, 0))
        r.send(ReminderEvent.Fire(ReminderKey(d, 2)), r.at(d, 22, 0)) shouldContain ShowNotification(ReminderKey(d, 2), true)
        r.send(ReminderEvent.Snooze, r.at(d, 22, 0)) shouldContain ScheduleAlarm(ReminderKey(d, 3), r.at(d, 23, 0))
        r.send(ReminderEvent.Fire(ReminderKey(d, 3)), r.at(d, 23, 0)) shouldContain ShowNotification(ReminderKey(d, 3), false)
        // Третий показ без кнопки «Отложить»: Snooze не принимается.
        r.send(ReminderEvent.Snooze, r.at(d, 23, 1)) shouldBe emptyList()
        r.send(ReminderEvent.Dismiss, r.at(d, 23, 2))

        r.state shouldBe ReminderState.Missed(d, r.at(d, 23, 2), MissReason.DISMISSED_FINAL)
        r.log.shows.map { it.ordinal to it.snoozeOffered } shouldBe listOf(1 to true, 2 to true, 3 to false)
        r.log.snoozes.map { it.toInstant() } shouldBe listOf(r.at(d, 21, 0), r.at(d, 22, 0))
        r.log.outcome shouldBe ReminderOutcome.MISSED
        r.log.missReason shouldBe MissReason.DISMISSED_FINAL
        r.effects.count { it is Log && it.entry is ReminderLogEntry.Outcome } shouldBe 1
    }

    "dismiss without snooze → «пропущен»" {
        val r = Driver(d, kyiv)
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0))
        r.send(ReminderEvent.Dismiss, r.at(d, 21, 5))
        r.state.shouldBeInstanceOf<ReminderState.Missed>().reason shouldBe MissReason.DISMISSED_WITHOUT_SNOOZE
    }

    "no action until 23:59 → «пропущен»; early deadline is ignored (12.21)" {
        val r = Driver(d, kyiv)
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0))
        ReminderPolicy.deadline(r.state, kyiv) shouldBe r.at(d, 23, 59)
        r.send(ReminderEvent.DeadlineReached, r.at(d, 23, 58)) shouldBe emptyList()
        r.send(ReminderEvent.DeadlineReached, r.at(d, 23, 59)) shouldContain CancelNotification(ReminderKey(d, 1))
        r.state.shouldBeInstanceOf<ReminderState.Missed>().reason shouldBe MissReason.NOT_STARTED_BY_DEADLINE
        r.log.outcome shouldBe ReminderOutcome.MISSED
    }

    "dialogue started at 20:30 from the app → «начат», alarm cancelled, later events ignored (12.22)" {
        val r = Driver(d, kyiv)
        r.send(ReminderEvent.DialogueStarted, r.at(d, 20, 30)) shouldContain CancelAlarm(ReminderKey(d, 1))
        r.state shouldBe ReminderState.Started(d, r.at(d, 20, 30))
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0)) shouldBe emptyList()
        r.send(ReminderEvent.DeadlineReached, r.at(d, 23, 59)) shouldBe emptyList()
        r.log.outcome shouldBe ReminderOutcome.STARTED
        r.log.shows shouldBe emptyList()
        ReminderPolicy.deadline(r.state, kyiv) shouldBe null
    }

    "start while snoozed cancels the pending alarm; Start on shown cancels the notification" {
        val r = Driver(d, kyiv)
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0))
        r.send(ReminderEvent.Snooze, r.at(d, 21, 10))
        r.send(ReminderEvent.DialogueStarted, r.at(d, 21, 40)) shouldContain CancelAlarm(ReminderKey(d, 2))
        r.log.outcome shouldBe ReminderOutcome.STARTED

        val s = Driver(d, kyiv)
        s.send(ReminderEvent.Fire(ReminderKey(d, 1)), s.at(d, 21, 0))
        s.send(ReminderEvent.Start, s.at(d, 21, 1)) shouldContain CancelNotification(ReminderKey(d, 1))
        s.state.shouldBeInstanceOf<ReminderState.Started>()
    }

    "duplicate and stale Fire produce no effects (12.25)" {
        val r = Driver(d, kyiv)
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0))
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0)) shouldBe emptyList()
        r.send(ReminderEvent.Fire(ReminderKey(d.minusDays(1), 2)), r.at(d, 21, 1)) shouldBe emptyList()
        r.log.shows.size shouldBe 1
    }

    "23:30 with snooze to 00:30 → deadline 01:30, reminder belongs to day D" {
        val r = Driver(d, kyiv, LocalTime.of(23, 30))
        val next = d.plusDays(1)
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 23, 30))
        r.send(ReminderEvent.Snooze, r.at(d, 23, 30))
        ReminderPolicy.deadline(r.state, kyiv) shouldBe r.at(next, 1, 30)
        // 23:59 суток D не завершает сутки, пока ожидается отложенный показ.
        r.send(ReminderEvent.DeadlineReached, r.at(d, 23, 59)) shouldBe emptyList()
        r.send(ReminderEvent.Fire(ReminderKey(d, 2)), r.at(next, 0, 30)) shouldContain ShowNotification(ReminderKey(d, 2), true)
        r.state.day shouldBe d
        ReminderPolicy.deadline(r.state, kyiv) shouldBe r.at(next, 1, 30)
        r.send(ReminderEvent.DeadlineReached, r.at(next, 1, 30))
        r.state.shouldBeInstanceOf<ReminderState.Missed>().day shouldBe d
        r.log.day shouldBe d
    }

    "DST spring-forward day: 21:00 local, gap time shifted forward, ambiguous time takes earlier offset" {
        val spring = LocalDate.of(2024, 3, 31) // Kyiv: 03:00 EET → 04:00 EEST
        ReminderPolicy.firstFireAt(spring, LocalTime.of(21, 0), kyiv) shouldBe Instant.parse("2024-03-31T18:00:00Z")
        ReminderPolicy.firstFireAt(spring.minusDays(1), LocalTime.of(21, 0), kyiv) shouldBe Instant.parse("2024-03-30T19:00:00Z")
        ReminderPolicy.firstFireAt(spring, LocalTime.of(3, 30), kyiv) shouldBe Instant.parse("2024-03-31T01:30:00Z") // 04:30 EEST
        val autumn = LocalDate.of(2024, 10, 27) // Kyiv: 04:00 EEST → 03:00 EET
        ReminderPolicy.firstFireAt(autumn, LocalTime.of(3, 30), kyiv) shouldBe Instant.parse("2024-10-27T00:30:00Z")

        val r = Driver(spring, kyiv)
        r.send(ReminderEvent.Fire(ReminderKey(spring, 1)), Instant.parse("2024-03-31T18:00:00Z"))
        r.send(ReminderEvent.Snooze, Instant.parse("2024-03-31T18:00:00Z")) shouldContain
            ScheduleAlarm(ReminderKey(spring, 2), Instant.parse("2024-03-31T19:00:00Z"))
        ReminderPolicy.deadline(r.state, kyiv) shouldBe Instant.parse("2024-03-31T20:59:00Z")
    }

    "dayToPlan: today before the time, tomorrow after it or after an outcome or a show" {
        val time = ReminderPolicy.DEFAULT_TIME
        val before = ZonedDateTime.of(d, LocalTime.of(20, 0), kyiv).toInstant()
        val after = ZonedDateTime.of(d, LocalTime.of(21, 30), kyiv).toInstant()
        ReminderPolicy.dayToPlan(before, time, kyiv, null) shouldBe d
        ReminderPolicy.dayToPlan(after, time, kyiv, null) shouldBe d.plusDays(1)
        val r = Driver(d, kyiv)
        r.send(ReminderEvent.DialogueStarted, before)
        ReminderPolicy.dayToPlan(before, time, kyiv, r.log) shouldBe d.plusDays(1)
        // Время изменено на 22:00 после первого показа: новое время со следующих суток.
        val shown = Driver(d, kyiv)
        shown.send(ReminderEvent.Fire(ReminderKey(d, 1)), shown.at(d, 21, 0))
        ReminderPolicy.dayToPlan(after, LocalTime.of(22, 0), kyiv, shown.log) shouldBe d.plusDays(1)
    }

    "ReminderLogs.stateOf restores the state; log round-trips through JSON" {
        val r = Driver(d, kyiv)
        ReminderLogs.stateOf(r.log, kyiv) shouldBe r.state
        r.send(ReminderEvent.Fire(ReminderKey(d, 1)), r.at(d, 21, 0))
        ReminderLogs.stateOf(r.log, kyiv) shouldBe r.state
        r.send(ReminderEvent.Snooze, r.at(d, 21, 5))
        ReminderLogs.stateOf(r.log, kyiv) shouldBe r.state
        r.send(ReminderEvent.Fire(ReminderKey(d, 2)), r.at(d, 22, 5))
        ReminderLogs.stateOf(r.log, kyiv) shouldBe r.state
        r.send(ReminderEvent.Dismiss, r.at(d, 22, 6))
        ReminderLogs.stateOf(r.log, kyiv) shouldBe r.state

        val json = Json.encodeToString(ReminderLog.serializer(), r.log)
        Json.decodeFromString(ReminderLog.serializer(), json) shouldBe r.log
        // Итог окончательный: второй итог не перезаписывает первый.
        val again = ReminderLogs.apply(r.log, ReminderLogEntry.Outcome(ReminderOutcome.STARTED, r.log.scheduledAt, null))
        again shouldBe r.log
    }
})
