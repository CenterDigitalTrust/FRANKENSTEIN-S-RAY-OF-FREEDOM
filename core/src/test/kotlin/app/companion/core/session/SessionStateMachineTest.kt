package app.companion.core.session

import app.companion.core.record.CloseReason
import app.companion.core.record.PauseExit
import app.companion.core.record.RecordEvent
import app.companion.core.session.SessionEffect.CancelPauseTimer
import app.companion.core.session.SessionEffect.CloseRecord
import app.companion.core.session.SessionEffect.DisableSensor
import app.companion.core.session.SessionEffect.EnableSensor
import app.companion.core.session.SessionEffect.OpenRecord
import app.companion.core.session.SessionEffect.PlayResumeBeep
import app.companion.core.session.SessionEffect.Record
import app.companion.core.session.SessionEffect.ShowMessage
import app.companion.core.session.SessionEffect.StartPauseTimer
import app.companion.core.session.SessionState.Ended
import app.companion.core.session.SessionState.Idle
import app.companion.core.session.SessionState.Paused
import app.companion.core.session.SessionState.Running
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class SessionStateMachineTest : StringSpec({
    val zone = "Europe/Kyiv"
    fun t(s: Long) = Timestamp(s, zone)
    fun reduce(state: SessionState, event: SessionEvent, at: Long = 0) = SessionStateMachine.reduce(state, event, t(at))
    val startBoth = SessionEvent.Start(cameraAvailable = true, micAvailable = true, consentValid = true, notificationsAllowed = true)
    val both = Running(camera = true, mic = true)
    val micOnly = Running(camera = false, mic = true)

    "start with both sensors opens record and enables camera and mic (3.1)" {
        val (s, fx) = reduce(Idle, startBoth)
        s shouldBe both
        fx shouldBe listOf(OpenRecord, EnableSensor(Sensor.CAMERA), EnableSensor(Sensor.MIC))
    }

    "start with one sensor runs with the remaining one and names the missing one (3.8, 2.2)" {
        val (s, fx) = reduce(Idle, startBoth.copy(cameraAvailable = false))
        s shouldBe micOnly
        fx shouldBe listOf(ShowMessage(SessionMessage.SENSOR_UNAVAILABLE, Sensor.CAMERA), OpenRecord, EnableSensor(Sensor.MIC))
    }

    "start with no sensors: no session, no record, message (3.8)" {
        val (s, fx) = reduce(Idle, startBoth.copy(cameraAvailable = false, micAvailable = false))
        s shouldBe Idle
        fx shouldBe listOf(ShowMessage(SessionMessage.NO_SENSORS_AVAILABLE))
    }

    "start without consent or notifications does not start" {
        reduce(Idle, startBoth.copy(consentValid = false)) shouldBe (Idle to listOf(ShowMessage(SessionMessage.CONSENT_REQUIRED)))
        reduce(Idle, startBoth.copy(notificationsAllowed = false)) shouldBe
            (Idle to listOf(ShowMessage(SessionMessage.NOTIFICATIONS_REQUIRED)))
    }

    "start while running is ignored" {
        reduce(both, startBoth) shouldBe (both to emptyList())
    }

    "pause disables sensors and records pause start (3.2, 3.7)" {
        val (s, fx) = reduce(both, SessionEvent.Pause, at = 100)
        s shouldBe Paused(before = both, since = t(100), until = null)
        fx shouldBe listOf(DisableSensor(Sensor.CAMERA), DisableSensor(Sensor.MIC), Record(RecordEvent.PauseStarted(t(100))))
    }

    "sensors stay off while paused: unrelated events give no enable effects (3.3)" {
        val paused = reduce(both, SessionEvent.Pause, at = 100).first
        reduce(paused, SessionEvent.Pause, at = 110) shouldBe (paused to emptyList())
        reduce(paused, SessionEvent.SensorsEnabled, at = 110) shouldBe (paused to emptyList())
    }

    "resume restores only sensors active before pause, same record (3.4, 4.8)" {
        val paused = reduce(micOnly, SessionEvent.Pause, at = 100).first
        val (resuming, fx1) = reduce(paused, SessionEvent.Resume, at = 200)
        fx1 shouldBe listOf(EnableSensor(Sensor.MIC))
        val (s, fx2) = reduce(resuming, SessionEvent.SensorsEnabled, at = 201)
        s shouldBe micOnly
        fx2 shouldBe listOf(Record(RecordEvent.PauseEnded(t(201), PauseExit.RESUME_PRESSED)))
        fx2 shouldNotContain OpenRecord
    }

    "timed pause starts timer; expiry resumes with beep and TIMER_EXPIRED (3.6, 3.7)" {
        for (d in PauseDuration.entries) {
            val (paused, fx) = reduce(both, SessionEvent.PauseFor(d), at = 1_000)
            val until = t(1_000 + d.minutes * 60)
            paused shouldBe Paused(before = both, since = t(1_000), until = until)
            fx shouldContain StartPauseTimer(until)
            val (resuming, fx2) = reduce(paused, SessionEvent.PauseExpired, at = until.epochSeconds)
            fx2 shouldBe listOf(EnableSensor(Sensor.CAMERA), EnableSensor(Sensor.MIC))
            val (s, fx3) = reduce(resuming, SessionEvent.SensorsEnabled, at = until.epochSeconds + 1)
            s shouldBe both
            fx3 shouldBe listOf(Record(RecordEvent.PauseEnded(t(until.epochSeconds + 1), PauseExit.TIMER_EXPIRED)), PlayResumeBeep)
        }
    }

    "resume before timed pause expires cancels timer and no beep (3.9)" {
        val paused = reduce(both, SessionEvent.PauseFor(PauseDuration.MIN_30), at = 0).first
        val (resuming, fx) = reduce(paused, SessionEvent.Resume, at = 60)
        fx.first() shouldBe CancelPauseTimer
        reduce(resuming, SessionEvent.PauseExpired, at = 1_800) shouldBe (resuming to emptyList())
        val (_, fx2) = reduce(resuming, SessionEvent.SensorsEnabled, at = 61)
        fx2 shouldNotContain PlayResumeBeep
    }

    "stop before timed pause expires cancels timer and no beep (3.9, 3.5)" {
        val paused = reduce(both, SessionEvent.PauseFor(PauseDuration.MIN_15), at = 0).first
        val (s, fx) = reduce(paused, SessionEvent.Stop, at = 60)
        s shouldBe Ended(CloseReason.USER_STOP)
        fx shouldBe listOf(
            CancelPauseTimer,
            Record(RecordEvent.PauseEnded(t(60), PauseExit.STOPPED)),
            CloseRecord(CloseReason.USER_STOP),
        )
    }

    "resume failure keeps paused, no pause-end record, names the sensor (3.10)" {
        val paused = reduce(both, SessionEvent.Pause, at = 0).first
        val resuming = reduce(paused, SessionEvent.Resume, at = 10).first
        val (s, fx) = reduce(resuming, SessionEvent.ResumeFailed(Sensor.CAMERA), at = 12)
        s.shouldBeInstanceOf<Paused>().resuming shouldBe null
        fx shouldBe listOf(
            DisableSensor(Sensor.CAMERA), DisableSensor(Sensor.MIC),
            ShowMessage(SessionMessage.RESUME_FAILED, Sensor.CAMERA),
        )
        fx.none { it is Record } shouldBe true
    }

    "stop while running disables sensors and closes record (3.5)" {
        reduce(micOnly, SessionEvent.Stop) shouldBe
            (Ended(CloseReason.USER_STOP) to listOf(DisableSensor(Sensor.MIC), CloseRecord(CloseReason.USER_STOP)))
    }

    "indicator gone or system stop ends session (4.10)" {
        reduce(both, SessionEvent.IndicatorGone).first shouldBe Ended(CloseReason.INDICATOR_GONE)
        reduce(both, SessionEvent.IndicatorGone).second shouldContain DisableSensor(Sensor.CAMERA)
        reduce(both, SessionEvent.SystemStopped).first shouldBe Ended(CloseReason.SYSTEM_KILLED)
        val paused = reduce(both, SessionEvent.Pause).first
        reduce(paused, SessionEvent.IndicatorGone).first shouldBe Ended(CloseReason.INDICATOR_GONE)
    }

    "one permission revoked continues with the other (2.8)" {
        val (s, fx) = reduce(both, SessionEvent.PermissionRevoked(setOf(Sensor.CAMERA)))
        s shouldBe micOnly
        fx shouldBe listOf(DisableSensor(Sensor.CAMERA), ShowMessage(SessionMessage.SENSOR_REVOKED, Sensor.CAMERA))
    }

    "revoking the last sensor or both ends the session (2.8)" {
        val (s, fx) = reduce(both, SessionEvent.PermissionRevoked(setOf(Sensor.CAMERA, Sensor.MIC)))
        s shouldBe Ended(CloseReason.PERMISSIONS_REVOKED)
        fx shouldContain CloseRecord(CloseReason.PERMISSIONS_REVOKED)
        fx shouldContain ShowMessage(SessionMessage.ALL_SENSORS_REVOKED)
        reduce(micOnly, SessionEvent.PermissionRevoked(setOf(Sensor.MIC))).first shouldBe Ended(CloseReason.PERMISSIONS_REVOKED)
    }

    "permission revoked during pause shrinks sensors restored on resume (2.8, 4.8)" {
        val paused = reduce(both, SessionEvent.Pause).first
        val s = reduce(paused, SessionEvent.PermissionRevoked(setOf(Sensor.CAMERA))).first
        reduce(s, SessionEvent.Resume).second shouldBe listOf(EnableSensor(Sensor.MIC))
    }

    "consent revoked ends session from running and paused (1.8)" {
        reduce(both, SessionEvent.ConsentRevoked) shouldBe (Ended(CloseReason.CONSENT_REVOKED) to listOf(
            DisableSensor(Sensor.CAMERA), DisableSensor(Sensor.MIC), CloseRecord(CloseReason.CONSENT_REVOKED),
        ))
        val paused = reduce(both, SessionEvent.Pause).first
        reduce(paused, SessionEvent.ConsentRevoked).first shouldBe Ended(CloseReason.CONSENT_REVOKED)
    }

    "new session can start after the previous one ended" {
        reduce(Ended(CloseReason.USER_STOP), startBoth).first shouldBe both
    }
})
