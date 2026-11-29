package app.companion.sensors.session

import app.companion.core.model.SignId
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.PauseExit
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderKeyAt
import app.companion.core.session.IndicatorAction
import app.companion.core.session.IndicatorStatus
import app.companion.core.session.PauseDuration
import app.companion.core.session.Sensor
import app.companion.core.session.SessionMessage
import app.companion.core.session.SessionState
import app.companion.sensors.ServiceCommand
import app.companion.sensors.camera.CameraStatus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.LocalDate
import kotlinx.coroutines.test.runTest

class SessionControllerTest : FunSpec({

    fun Rig.record(): ActiveSessionRecord = store.saved.single() as ActiveSessionRecord

    test("start shows the indicator before the record and sensors") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)

            rig.controller.state.value shouldBe SessionState.Running(camera = true, mic = true)
            rig.log.take(5) shouldContainExactly
                listOf("indicator.show", "private.start", "record.open", "camera.start", "mic.start")
            rig.indicator.models.first().actions shouldContainExactly listOf(IndicatorAction.PAUSE, IndicatorAction.STOP)
            rig.battery.running shouldBe true
        }
    }

    test("start without a visible indicator enables nothing and creates no record") {
        runTest {
            val rig = Rig(this)
            rig.indicator.allowed = false
            rig.send(ServiceCommand.Start)

            rig.controller.state.value shouldBe SessionState.Idle
            rig.log shouldContainExactly listOf("indicator.show")
            rig.messages shouldContainExactly listOf(SessionMessage.NOTIFICATIONS_REQUIRED to null)
            rig.finished shouldBe 1
        }
    }

    test("pause and resume keep one record, no beep on manual resume") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.advance(5_000)
            rig.send(ServiceCommand.Pause)

            rig.controller.state.value.shouldBeInstanceOf<SessionState.Paused>()
            rig.camera.status.value shouldBe CameraStatus.OFF
            rig.log shouldContain "mic.stop"
            val paused = rig.indicator.models.last()
            paused.paused shouldBe true
            paused.actions shouldContainExactly listOf(IndicatorAction.RESUME, IndicatorAction.STOP)

            rig.advance(5_000)
            rig.send(ServiceCommand.Resume)
            rig.controller.state.value shouldBe SessionState.Running(camera = true, mic = true)
            rig.indicator.models.last().paused shouldBe false
            rig.beeps shouldBe 0

            rig.send(ServiceCommand.Stop)
            rig.record().pauses.single().exit shouldBe PauseExit.RESUME_PRESSED
        }
    }

    test("timed pause resumes after 15 minutes with one beep") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.send(ServiceCommand.PauseFor(PauseDuration.MIN_15))

            rig.advance(15 * 60_000L - 1_000)
            rig.controller.state.value.shouldBeInstanceOf<SessionState.Paused>()
            rig.advance(2_000)
            rig.controller.state.value shouldBe SessionState.Running(camera = true, mic = true)
            rig.beeps shouldBe 1

            rig.send(ServiceCommand.Stop)
            rig.record().pauses.single().exit shouldBe PauseExit.TIMER_EXPIRED
        }
    }

    test("resume stays paused when the camera does not come up in 2 s") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.send(ServiceCommand.Pause)
            rig.camera.available = false
            rig.send(ServiceCommand.Resume)
            rig.advance(2_100)

            val state = rig.controller.state.value.shouldBeInstanceOf<SessionState.Paused>()
            state.resuming shouldBe null
            rig.camera.status.value shouldBe CameraStatus.OFF
            rig.messages shouldContain (SessionMessage.RESUME_FAILED to Sensor.CAMERA)
        }
    }

    test("stop ends the session, removes the indicator and clears memory") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.camera.signs.tryEmit(setOf(SignId("bottle")))
            rig.test.testScheduler.runCurrent()
            rig.window.current() shouldContain SignId("bottle")

            rig.send(ServiceCommand.Stop)
            rig.controller.state.value shouldBe SessionState.Ended(CloseReason.USER_STOP)
            rig.camera.status.value shouldBe CameraStatus.OFF
            rig.indicator.removed shouldBe 1
            rig.window.current().shouldBeEmpty()
            rig.battery.running shouldBe false
            rig.record().closeReason shouldBe CloseReason.USER_STOP
            rig.finished shouldBe 1
            // Индикатор убран до закрытия записи (4.6).
            (rig.log.indexOf("indicator.remove") < rig.log.indexOf("record.save")) shouldBe true

            rig.speech.fragments.tryEmit("after stop")
            rig.test.testScheduler.runCurrent()
            rig.risk.transcripts.shouldBeEmpty()
        }
    }

    test("indicator dismissal ends the session as INDICATOR_GONE") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.send(ServiceCommand.PauseFor(PauseDuration.MIN_30))
            rig.send(ServiceCommand.IndicatorDismissed)

            rig.controller.state.value shouldBe SessionState.Ended(CloseReason.INDICATOR_GONE)
            rig.record().closeReason shouldBe CloseReason.INDICATOR_GONE
            rig.advance(31 * 60_000L)
            rig.beeps shouldBe 0
            rig.log.count { it == "camera.start" } shouldBe 1
        }
    }

    test("system stop closes the record as interrupted by the system") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.controller.shutdown()
            rig.test.testScheduler.runCurrent()

            rig.record().closeReason shouldBe CloseReason.SYSTEM_KILLED
            rig.camera.status.value shouldBe CameraStatus.OFF
        }
    }

    test("camera unavailable and battery economy reach the indicator model") {
        runTest {
            val rig = Rig(this)
            rig.camera.available = false
            rig.send(ServiceCommand.Start)

            val model = rig.indicator.models.last()
            model.statuses shouldContain IndicatorStatus.CAMERA_UNAVAILABLE
            model.cameraActive shouldBe false
            model.micActive shouldBe true

            rig.battery.economy.value = true
            rig.battery.frameRate.value = 1
            rig.test.testScheduler.runCurrent()
            rig.indicator.models.last().statuses shouldContain IndicatorStatus.BATTERY_ECONOMY
            rig.camera.frameRates.last() shouldBe 1
        }
    }

    test("signs, loudness and transcripts reach the risk agent only while running") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.camera.signs.tryEmit(setOf(SignId("bottle")))
            rig.speech.rms.tryEmit(90f)
            rig.speech.fragments.tryEmit("let's go")
            rig.test.testScheduler.runCurrent()

            rig.risk.signs shouldContain setOf(SignId("bottle"))
            rig.risk.signs shouldContain setOf(SignId("bottle"), LOUD)
            rig.risk.transcripts shouldContainExactly listOf("let's go")

            rig.send(ServiceCommand.Pause)
            rig.speech.fragments.tryEmit("during pause")
            rig.camera.signs.tryEmit(setOf(SignId("knife")))
            rig.test.testScheduler.runCurrent()
            rig.risk.transcripts shouldNotContain "during pause"
            rig.risk.signs.flatten() shouldNotContain SignId("knife")
        }
    }

    test("session timer fires the evening reminder once through the callback") {
        runTest {
            val rig = Rig(this)
            val key = ReminderKey(LocalDate.of(2024, 5, 1), 1)
            rig.reminders.nextPlanned.value = ReminderKeyAt(key, START.plusSeconds(60))
            rig.send(ServiceCommand.Start)

            rig.advance(59_000)
            rig.reminders.fired.shouldBeEmpty()
            rig.advance(2_000)
            rig.reminders.fired shouldContainExactly listOf(key)

            rig.reminders.nextPlanned.value = null
            rig.test.testScheduler.runCurrent()
            rig.reminders.nextPlanned.value = ReminderKeyAt(key, START.plusSeconds(60))
            rig.advance(60_000)
            rig.reminders.fired shouldContainExactly listOf(key)
        }
    }

    test("private output runs for the whole session, through pause, and stops once at the end") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.privateOutput.running shouldBe true

            rig.send(ServiceCommand.Pause)
            rig.privateOutput.running shouldBe true
            rig.send(ServiceCommand.Resume)

            rig.send(ServiceCommand.Stop)
            rig.privateOutput.running shouldBe false
            rig.log.count { it == "private.start" } shouldBe 1
            rig.log.count { it == "private.stop" } shouldBe 1
            // Датчики выключены и Индикатор убран раньше, чем остановлен маршрут.
            (rig.log.indexOf("indicator.remove") < rig.log.indexOf("private.stop")) shouldBe true

            rig.controller.shutdown()
            rig.test.testScheduler.runCurrent()
            rig.log.count { it == "private.stop" } shouldBe 1
        }
    }

    test("private output is not started without a visible indicator") {
        runTest {
            val rig = Rig(this)
            rig.indicator.allowed = false
            rig.send(ServiceCommand.Start)

            rig.log shouldNotContain "private.start"
        }
    }

    test("system stop stops the private output") {
        runTest {
            val rig = Rig(this)
            rig.send(ServiceCommand.Start)
            rig.controller.shutdown()
            rig.test.testScheduler.runCurrent()

            rig.privateOutput.running shouldBe false
            rig.log.count { it == "private.stop" } shouldBe 1
        }
    }

    test("no reminder timer without an active session") {
        runTest {
            val rig = Rig(this)
            rig.reminders.nextPlanned.value = ReminderKeyAt(ReminderKey(LocalDate.of(2024, 5, 1), 1), START.plusSeconds(10))
            rig.advance(60_000)
            rig.reminders.fired.shouldBeEmpty()
        }
    }
})
