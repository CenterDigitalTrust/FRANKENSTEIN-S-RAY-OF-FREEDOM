package app.companion.core.reminder

import app.companion.core.FakeClock
import app.companion.core.InMemoryReminderLogStore
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest

private class RecordingEffects : ReminderEffects {
    val all = mutableListOf<ReminderEffect>()
    override suspend fun execute(effects: List<ReminderEffect>) {
        synchronized(all) { all += effects }
    }
    fun shows() = synchronized(all) { all.filterIsInstance<ReminderEffect.ShowNotification>() }
}

class ReminderControllerTest : StringSpec({
    val zone = ZoneId.of("Europe/Kyiv")
    val day = LocalDate.of(2024, 1, 1)
    val firstAt = Instant.parse("2024-01-01T19:00:00Z") // 21:00 по Киеву
    val key1 = ReminderKey(day, 1)
    val key2 = ReminderKey(day, 2)

    fun controller(store: ReminderLogStore, clock: FakeClock, effects: RecordingEffects = RecordingEffects()) =
        ReminderController(store, effects, { ReminderSettings(zone = zone) }, clock)

    "два источника срабатывают одновременно — показ ровно один (12.25)" {
        runTest {
            val store = InMemoryReminderLogStore()
            val clock = FakeClock(Instant.parse("2024-01-01T09:00:00Z"), zone)
            val effects = RecordingEffects()
            val alarmSide = controller(store, clock, effects)
            val serviceSide = controller(store, clock, effects)
            alarmSide.replan()
            serviceSide.replan()
            clock.set(firstAt)
            val results = listOf(
                async { alarmSide.fire(key1) },
                async { serviceSide.fire(key1) },
                async { alarmSide.fire(key1) },
            ).awaitAll()
            results.count { it } shouldBe 1
            effects.shows() shouldBe listOf(ReminderEffect.ShowNotification(key1, snoozeAllowed = true))
        }
    }

    "отложение ставит следующий показ на нажатие + 60 минут (12.19)" {
        runTest {
            val store = InMemoryReminderLogStore()
            val clock = FakeClock(Instant.parse("2024-01-01T09:00:00Z"), zone)
            val effects = RecordingEffects()
            val rc = controller(store, clock, effects)
            rc.replan()
            rc.nextPlanned.value shouldBe ReminderKeyAt(key1, firstAt)
            clock.set(firstAt)
            rc.fire(key1) shouldBe true
            clock.advance(Duration.ofMinutes(7))
            val pressed = clock.now()
            rc.onSnooze(key1) shouldBe true
            val next = pressed.plus(Duration.ofMinutes(60))
            effects.all shouldContain ReminderEffect.ScheduleAlarm(key2, next)
            rc.nextPlanned.value shouldBe ReminderKeyAt(key2, next)
            store.snapshot()[day]!!.snoozes.size shouldBe 1
        }
    }

    "диалог начат из приложения до следующего показа — оставшиеся отменены, итог «начат» (12.22)" {
        runTest {
            val store = InMemoryReminderLogStore()
            val clock = FakeClock(Instant.parse("2024-01-01T09:00:00Z"), zone)
            val effects = RecordingEffects()
            val rc = controller(store, clock, effects)
            rc.replan()
            clock.set(firstAt)
            rc.fire(key1)
            rc.onSnooze(key1)
            clock.advance(Duration.ofMinutes(20))
            rc.onDialogueStarted() shouldBe true
            effects.all shouldContain ReminderEffect.CancelAlarm(key2)
            store.snapshot()[day]!!.outcome shouldBe ReminderOutcome.STARTED
            // Отложенный будильник, если всё же сработает, ничего не показывает.
            clock.advance(Duration.ofMinutes(40))
            rc.fire(key2) shouldBe false
            effects.shows().size shouldBe 1
            rc.nextPlanned.value?.key shouldBe ReminderKey(day.plusDays(1), 1)
        }
    }

    "сбой хранилища — напоминание всё равно показано" {
        runTest {
            val store = InMemoryReminderLogStore().apply { failAll = true }
            val clock = FakeClock(Instant.parse("2024-01-01T09:00:00Z"), zone)
            val effects = RecordingEffects()
            val rc = controller(store, clock, effects)
            rc.replan()
            clock.set(firstAt)
            rc.fire(key1) shouldBe true
            rc.fire(key1) shouldBe false
            effects.shows() shouldBe listOf(ReminderEffect.ShowNotification(key1, snoozeAllowed = true))
        }
    }

    "процесс запущен будильником при нечитаемом журнале — первый показ не теряется" {
        runTest {
            val store = InMemoryReminderLogStore().apply { failAll = true }
            val clock = FakeClock(firstAt.plusSeconds(2), zone)
            val effects = RecordingEffects()
            controller(store, clock, effects).fire(key1) shouldBe true
            effects.shows().size shouldBe 1
        }
    }

    "replan после перезапуска восстанавливает состояние из журнала" {
        runTest {
            val store = InMemoryReminderLogStore()
            val clock = FakeClock(Instant.parse("2024-01-01T09:00:00Z"), zone)
            val before = controller(store, clock)
            before.replan()
            clock.set(firstAt)
            before.fire(key1)
            clock.advance(Duration.ofMinutes(3))
            before.onSnooze(key1)
            val next = clock.now().plus(Duration.ofMinutes(60))

            clock.advance(Duration.ofMinutes(10))
            val effects = RecordingEffects()
            val after = controller(store, clock, effects)
            after.replan()
            after.current() shouldBe ReminderState.Snoozed(day, 1, next)
            effects.all shouldContain ReminderEffect.ScheduleAlarm(key2, next)
            after.nextPlanned.value shouldBe ReminderKeyAt(key2, next)
            clock.set(next)
            after.fire(key2) shouldBe true
            effects.shows() shouldBe listOf(ReminderEffect.ShowNotification(key2, snoozeAllowed = true))
        }
    }

    "reset после удаления журнала — удалённые сутки не возвращаются из памяти (15.6)" {
        runTest {
            val store = InMemoryReminderLogStore()
            val clock = FakeClock(Instant.parse("2024-01-01T09:00:00Z"), zone)
            val rc = controller(store, clock)
            rc.replan()
            clock.set(firstAt)
            rc.fire(key1) shouldBe true
            store.deleteAll()
            rc.reset()
            rc.current() shouldBe null
            rc.nextPlanned.value shouldBe null

            rc.replan()
            val log = store.snapshot()[day]!!
            log.shows shouldBe emptyList()
            // Журнал пуст: сутки планируются заново, прежний показ из памяти не восстановлен.
            rc.nextPlanned.value?.key shouldBe key1
            rc.current() shouldBe ReminderState.Scheduled(day, firstAt)
        }
    }
})
