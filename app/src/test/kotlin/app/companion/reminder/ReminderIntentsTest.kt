package app.companion.reminder

import app.companion.core.reminder.ReminderEffect
import app.companion.core.reminder.ReminderKey
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.LocalDate

class ReminderIntentsTest : FunSpec({
    val day = LocalDate.of(2026, 5, 1)

    test("time zone, time and exact alarm permission broadcasts map to replan (conflict 6)") {
        listOf(
            "android.intent.action.TIMEZONE_CHANGED",
            "android.intent.action.TIME_SET",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        ).forEach { action ->
            ReminderIntents.parse(action, null, 0) shouldBe ReminderCommand.Replan
        }
        // Перезагрузки в перечне нет: RECEIVE_BOOT_COMPLETED не входит в 2.5.
        ReminderIntents.parse("android.intent.action.BOOT_COMPLETED", null, 0) shouldBe null
    }

    test("own actions carry the day and the show number") {
        val key = ReminderKey(day, 2)
        ReminderIntents.parse(ReminderIntents.ACTION_FIRE, "2026-05-01", 2) shouldBe ReminderCommand.Fire(key)
        ReminderIntents.parse(ReminderIntents.ACTION_SNOOZE, "2026-05-01", 2) shouldBe ReminderCommand.Snooze(key)
        ReminderIntents.parse(ReminderIntents.ACTION_DISMISSED, "2026-05-01", 2) shouldBe ReminderCommand.Dismiss(key)
        ReminderIntents.parse(ReminderIntents.ACTION_DEADLINE, "2026-05-01", 0) shouldBe ReminderCommand.Deadline(day)
    }

    test("damaged extras and foreign actions are ignored") {
        ReminderIntents.parse(ReminderIntents.ACTION_FIRE, "2026-05-01", 0) shouldBe null
        ReminderIntents.parse(ReminderIntents.ACTION_FIRE, "2026-05-01", 4) shouldBe null
        ReminderIntents.parse(ReminderIntents.ACTION_SNOOZE, "not-a-date", 1) shouldBe null
        ReminderIntents.parse(ReminderIntents.ACTION_DISMISSED, null, 1) shouldBe null
        ReminderIntents.parse(ReminderIntents.ACTION_DEADLINE, null, 0) shouldBe null
        ReminderIntents.parse("app.companion.help.action.OPEN", "2026-05-01", 1) shouldBe null
        ReminderIntents.parse(null, "2026-05-01", 1) shouldBe null
        // «Начать» идёт на MainActivity, не в приёмник.
        ReminderIntents.parse(ReminderIntents.ACTION_START, "2026-05-01", 1) shouldBe null
    }

    test("start key is read only from the Start intent") {
        ReminderIntents.startKey(ReminderIntents.ACTION_START, "2026-05-01", 3) shouldBe ReminderKey(day, 3)
        ReminderIntents.startKey(ReminderIntents.ACTION_SNOOZE, "2026-05-01", 1) shouldBe null
        ReminderIntents.startKey(null, null, 0) shouldBe null
    }

    test("show alarm is exact only with the permission; deadline alarm is always inexact (12.24)") {
        ReminderAlarms.showMode(canScheduleExact = true) shouldBe AlarmMode.EXACT
        ReminderAlarms.showMode(canScheduleExact = false) shouldBe AlarmMode.INEXACT

        val at = Instant.parse("2026-05-01T18:00:00Z")
        val show = ReminderEffect.ScheduleAlarm(ReminderKey(day, 1), at)
        ReminderAlarms.request(show, canScheduleExact = true) shouldBe AlarmRequest(
            action = ReminderIntents.ACTION_FIRE,
            requestCode = ReminderIntents.REQUEST_FIRE,
            mode = AlarmMode.EXACT,
            atMillis = at.toEpochMilli(),
            day = day,
            ordinal = 1,
        )
        ReminderAlarms.request(show, canScheduleExact = false).mode shouldBe AlarmMode.INEXACT

        val deadline = ReminderAlarms.request(ReminderEffect.ScheduleDeadline(day, at))
        deadline.mode shouldBe AlarmMode.INEXACT
        deadline.action shouldBe ReminderIntents.ACTION_DEADLINE
        deadline.requestCode shouldBe ReminderIntents.REQUEST_DEADLINE
    }

    test("snooze button only while snoozes remain (12.20)") {
        ReminderNotices.actions(snoozeAllowed = true) shouldBe listOf(ReminderAction.START, ReminderAction.SNOOZE)
        ReminderNotices.actions(snoozeAllowed = false) shouldBe listOf(ReminderAction.START)
    }
})
