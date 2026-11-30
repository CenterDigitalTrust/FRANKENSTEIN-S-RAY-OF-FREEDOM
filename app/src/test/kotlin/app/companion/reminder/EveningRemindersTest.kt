package app.companion.reminder

import app.companion.core.FakeClock
import app.companion.core.InMemoryReminderLogStore
import app.companion.core.reminder.MissReason
import app.companion.core.reminder.ReminderController
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderOutcome
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest

private class FakeAlarms(var exact: Boolean = true) : ReminderAlarmPort {
    val scheduled = mutableListOf<AlarmRequest>()
    var fireCancels = 0
    var deadlineCancels = 0

    override fun schedule(request: AlarmRequest) {
        scheduled += request
    }

    override fun cancelFire() {
        fireCancels++
    }

    override fun cancelDeadline() {
        deadlineCancels++
    }

    override fun canScheduleExactAlarms(): Boolean = exact

    fun lastFire(): AlarmRequest? = scheduled.lastOrNull { it.action == ReminderIntents.ACTION_FIRE }
    fun lastDeadline(): AlarmRequest? = scheduled.lastOrNull { it.action == ReminderIntents.ACTION_DEADLINE }
}

private class FakeNotifications : ReminderNotificationPort {
    val shown = mutableListOf<Pair<ReminderKey, Boolean>>()
    var cancels = 0

    override fun show(key: ReminderKey, snoozeAllowed: Boolean) {
        shown += key to snoozeAllowed
    }

    override fun cancel() {
        cancels++
    }
}

private class Rig(time: LocalTime = LocalTime.of(20, 30), exact: Boolean = true, var ready: Boolean = true) {
    val zone: ZoneId = ZoneId.of("Europe/Kyiv")
    val clock = FakeClock(Instant.parse("2024-01-01T09:00:00Z"), zone)
    val store = InMemoryReminderLogStore()
    val alarms = FakeAlarms(exact)
    val notes = FakeNotifications()
    val effects = AndroidReminderEffects(alarms, notes)
    val cache = ReminderSettingsCache { zone }
    var prefs = ReminderPrefs(time, null)
    val controller = ReminderController(store, effects, cache::settings, clock)
    val reminders = EveningReminders(controller, cache, load = { prefs }, ready = { ready }, cancelDevice = effects::cancelAll)
}

class EveningRemindersTest : FunSpec({
    val day = LocalDate.of(2024, 1, 1)
    // 20:30 и 23:59 по Киеву (UTC+2).
    val firstAt = Instant.parse("2024-01-01T18:30:00Z")
    val endOfDay = Instant.parse("2024-01-01T21:59:00Z")

    test("replan plans the saved evening time with an exact alarm when allowed (12.1)") {
        runTest {
            val rig = Rig()
            rig.reminders.replan()
            rig.alarms.lastFire() shouldBe AlarmRequest(
                ReminderIntents.ACTION_FIRE, ReminderIntents.REQUEST_FIRE, AlarmMode.EXACT, firstAt.toEpochMilli(), day, 1,
            )
            rig.alarms.lastDeadline()?.atMillis shouldBe endOfDay.toEpochMilli()
            rig.alarms.lastDeadline()?.mode shouldBe AlarmMode.INEXACT
            rig.controller.nextPlanned.value?.at shouldBe firstAt
        }
    }

    test("without the exact alarm permission the show alarm is inexact (12.24)") {
        runTest {
            val rig = Rig(exact = false)
            rig.reminders.replan()
            rig.alarms.lastFire()?.mode shouldBe AlarmMode.INEXACT
        }
    }

    test("new evening time is applied on replan before the first show") {
        runTest {
            val rig = Rig()
            rig.reminders.replan()
            rig.prefs = ReminderPrefs(LocalTime.of(21, 0), null)
            rig.reminders.replan()
            rig.alarms.lastFire()?.atMillis shouldBe Instant.parse("2024-01-01T19:00:00Z").toEpochMilli()
        }
    }

    test("without language and consent reminders are off: nothing planned, alarms and notification cancelled") {
        runTest {
            val rig = Rig(ready = false)
            rig.reminders.replan()
            rig.alarms.scheduled.shouldBeEmpty()
            rig.alarms.fireCancels shouldBe 1
            rig.alarms.deadlineCancels shouldBe 1
            rig.notes.cancels shouldBe 1
            rig.controller.nextPlanned.value shouldBe null
            rig.reminders.fire(ReminderKey(day, 1)) shouldBe false
            rig.notes.shown.shouldBeEmpty()
        }
    }

    test("two snoozes of one hour; the third reminder comes without Snooze (12.19, 12.20)") {
        runTest {
            val rig = Rig()
            rig.reminders.replan()
            rig.clock.set(firstAt)
            rig.reminders.fire(ReminderKey(day, 1)) shouldBe true
            rig.clock.advance(Duration.ofMinutes(2))
            rig.reminders.snooze(ReminderKey(day, 1)) shouldBe true
            val second = rig.clock.now().plus(Duration.ofMinutes(60))
            rig.alarms.lastFire()?.atMillis shouldBe second.toEpochMilli()
            rig.alarms.lastFire()?.ordinal shouldBe 2

            rig.clock.set(second)
            rig.reminders.fire(ReminderKey(day, 2)) shouldBe true
            rig.reminders.snooze(ReminderKey(day, 2)) shouldBe true
            rig.clock.advance(Duration.ofMinutes(60))
            rig.reminders.fire(ReminderKey(day, 3)) shouldBe true
            rig.reminders.snooze(ReminderKey(day, 3)) shouldBe false

            rig.notes.shown shouldBe listOf(
                ReminderKey(day, 1) to true,
                ReminderKey(day, 2) to true,
                ReminderKey(day, 3) to false,
            )
            // Каждое отложение убирает показанное уведомление.
            rig.notes.cancels shouldBe 2
            rig.store.snapshot()[day]!!.snoozes.size shouldBe 2
        }
    }

    test("dismissing the reminder records 'missed' (12.21)") {
        runTest {
            val rig = Rig()
            rig.reminders.replan()
            rig.clock.set(firstAt)
            rig.reminders.fire(ReminderKey(day, 1))
            rig.reminders.dismiss(ReminderKey(day, 1)) shouldBe true
            val log = rig.store.snapshot()[day]!!
            log.outcome shouldBe ReminderOutcome.MISSED
            log.missReason shouldBe MissReason.DISMISSED_WITHOUT_SNOOZE
            // Следующие сутки планируются сразу.
            rig.alarms.lastFire()?.day shouldBe day.plusDays(1)
        }
    }

    test("Start records 'started' and removes the notification (12.1)") {
        runTest {
            val rig = Rig()
            rig.reminders.replan()
            rig.clock.set(firstAt)
            rig.reminders.fire(ReminderKey(day, 1))
            rig.reminders.start(ReminderKey(day, 1)) shouldBe true
            rig.notes.cancels shouldBe 1
            rig.store.snapshot()[day]!!.outcome shouldBe ReminderOutcome.STARTED
            // Вечерний диалог открылся: повторная отметка ничего не меняет.
            rig.reminders.dialogueStarted() shouldBe false
        }
    }

    test("session timer and alarm share one show (12.25)") {
        runTest {
            val rig = Rig()
            rig.reminders.replan()
            rig.clock.set(firstAt)
            rig.reminders.session.fire(ReminderKey(day, 1)) shouldBe true
            rig.reminders.fire(ReminderKey(day, 1)) shouldBe false
            rig.notes.shown.size shouldBe 1
        }
    }

    test("cancelAll after a show removes alarms and notification and forgets the state (15.6)") {
        runTest {
            val rig = Rig()
            rig.reminders.replan()
            rig.clock.set(firstAt)
            rig.reminders.fire(ReminderKey(day, 1))
            rig.store.deleteAll()
            rig.reminders.cancelAll()
            rig.notes.cancels shouldBe 1
            rig.alarms.fireCancels shouldBe 2 // показ отменил свой будильник, затем cancelAll
            rig.alarms.deadlineCancels shouldBe 1
            rig.controller.current() shouldBe null
            rig.controller.nextPlanned.value shouldBe null
            rig.store.snapshot().isEmpty() shouldBe true
        }
    }
})
