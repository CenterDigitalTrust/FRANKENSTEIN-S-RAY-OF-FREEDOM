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

/**
 * Чистая машина состояний Активной_сессии: `(state, event, now) -> (state, effects)`.
 * События, неуместные в текущем состоянии, ничего не меняют и не дают эффектов.
 */
object SessionStateMachine {
    fun reduce(state: SessionState, event: SessionEvent, now: Timestamp): Pair<SessionState, List<SessionEffect>> =
        when (state) {
            Idle, is Ended -> if (event is SessionEvent.Start) start(state, event) else state to emptyList()
            is Running -> running(state, event, now)
            is Paused -> paused(state, event, now)
        }

    private fun start(state: SessionState, e: SessionEvent.Start): Pair<SessionState, List<SessionEffect>> {
        if (!e.consentValid) return state to listOf(ShowMessage(SessionMessage.CONSENT_REQUIRED))
        if (!e.notificationsAllowed) return state to listOf(ShowMessage(SessionMessage.NOTIFICATIONS_REQUIRED))
        if (!e.cameraAvailable && !e.micAvailable) return state to listOf(ShowMessage(SessionMessage.NO_SENSORS_AVAILABLE))
        val running = Running(camera = e.cameraAvailable, mic = e.micAvailable)
        val effects = buildList {
            // Сообщение о недоступном датчике показывается до начала сессии (2.2, 2.3).
            if (!e.cameraAvailable) add(ShowMessage(SessionMessage.SENSOR_UNAVAILABLE, Sensor.CAMERA))
            if (!e.micAvailable) add(ShowMessage(SessionMessage.SENSOR_UNAVAILABLE, Sensor.MIC))
            add(OpenRecord)
            running.sensors.forEach { add(EnableSensor(it)) }
        }
        return running to effects
    }

    private fun running(s: Running, e: SessionEvent, now: Timestamp): Pair<SessionState, List<SessionEffect>> = when (e) {
        SessionEvent.Pause -> pause(s, now, until = null)
        is SessionEvent.PauseFor -> pause(s, now, until = Timestamp(now.epochSeconds + e.duration.minutes * 60, now.zoneId))
        SessionEvent.Stop -> end(s.sensors, CloseReason.USER_STOP)
        SessionEvent.IndicatorGone -> end(s.sensors, CloseReason.INDICATOR_GONE)
        SessionEvent.ConsentRevoked -> end(s.sensors, CloseReason.CONSENT_REVOKED)
        SessionEvent.SystemStopped -> end(s.sensors, CloseReason.SYSTEM_KILLED)
        is SessionEvent.PermissionRevoked -> {
            val remaining = s.sensors - e.sensors
            if (remaining.isEmpty()) {
                end(s.sensors, CloseReason.PERMISSIONS_REVOKED, ShowMessage(SessionMessage.ALL_SENSORS_REVOKED))
            } else {
                val lost = s.sensors intersect e.sensors
                runningOf(remaining) to lost.flatMap { listOf(DisableSensor(it), ShowMessage(SessionMessage.SENSOR_REVOKED, it)) }
            }
        }
        else -> s to emptyList()
    }

    private fun pause(s: Running, now: Timestamp, until: Timestamp?): Pair<SessionState, List<SessionEffect>> {
        val effects = buildList {
            s.sensors.forEach { add(DisableSensor(it)) }
            if (until != null) add(StartPauseTimer(until))
            add(Record(RecordEvent.PauseStarted(now)))
        }
        return Paused(before = s, since = now, until = until) to effects
    }

    private fun paused(s: Paused, e: SessionEvent, now: Timestamp): Pair<SessionState, List<SessionEffect>> = when (e) {
        SessionEvent.Resume ->
            if (s.resuming != null) s to emptyList()
            else s.copy(until = null, resuming = PauseExit.RESUME_PRESSED) to
                (listOfNotNull(CancelPauseTimer.takeIf { s.until != null }) + s.before.sensors.map(::EnableSensor))
        SessionEvent.PauseExpired ->
            if (s.resuming != null || s.until == null) s to emptyList()
            else s.copy(until = null, resuming = PauseExit.TIMER_EXPIRED) to s.before.sensors.map(::EnableSensor)
        SessionEvent.SensorsEnabled -> {
            val exit = s.resuming
            if (exit == null) {
                s to emptyList()
            } else {
                s.before to buildList {
                    add(Record(RecordEvent.PauseEnded(now, exit)))
                    if (exit == PauseExit.TIMER_EXPIRED) add(PlayResumeBeep)
                }
            }
        }
        is SessionEvent.ResumeFailed ->
            if (s.resuming == null) s to emptyList()
            // Запись не меняется (3.10); включившиеся датчики снова выключаются.
            else s.copy(resuming = null) to
                (s.before.sensors.map(::DisableSensor) + ShowMessage(SessionMessage.RESUME_FAILED, e.sensor))
        SessionEvent.Stop -> endPaused(s, now, CloseReason.USER_STOP)
        SessionEvent.IndicatorGone -> endPaused(s, now, CloseReason.INDICATOR_GONE)
        SessionEvent.ConsentRevoked -> endPaused(s, now, CloseReason.CONSENT_REVOKED)
        SessionEvent.SystemStopped -> endPaused(s, now, CloseReason.SYSTEM_KILLED)
        is SessionEvent.PermissionRevoked -> {
            val remaining = s.before.sensors - e.sensors
            if (remaining.isEmpty()) {
                endPaused(s, now, CloseReason.PERMISSIONS_REVOKED, ShowMessage(SessionMessage.ALL_SENSORS_REVOKED))
            } else {
                val lost = s.before.sensors intersect e.sensors
                val disable = if (s.resuming != null) lost.map(::DisableSensor) else emptyList()
                s.copy(before = runningOf(remaining)) to
                    (disable + lost.map { ShowMessage(SessionMessage.SENSOR_REVOKED, it) })
            }
        }
        else -> s to emptyList()
    }

    private fun end(active: Set<Sensor>, reason: CloseReason, vararg extra: SessionEffect): Pair<SessionState, List<SessionEffect>> =
        Ended(reason) to (active.map(::DisableSensor) + CloseRecord(reason) + extra)

    private fun endPaused(s: Paused, now: Timestamp, reason: CloseReason, vararg extra: SessionEffect): Pair<SessionState, List<SessionEffect>> {
        val effects = buildList {
            if (s.until != null) add(CancelPauseTimer) // без сигнала возобновления (3.9)
            if (s.resuming != null) s.before.sensors.forEach { add(DisableSensor(it)) }
            add(Record(RecordEvent.PauseEnded(now, PauseExit.STOPPED)))
            add(CloseRecord(reason))
            addAll(extra)
        }
        return Ended(reason) to effects
    }

    private fun runningOf(sensors: Set<Sensor>) = Running(camera = Sensor.CAMERA in sensors, mic = Sensor.MIC in sensors)
}
