package app.companion.core.session

import app.companion.core.record.CloseReason
import app.companion.core.record.PauseExit
import app.companion.core.session.IndicatorAction.PAUSE
import app.companion.core.session.IndicatorAction.RESUME
import app.companion.core.session.IndicatorAction.STOP
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

class IndicatorMapperTest : StringSpec({
    val t0 = Timestamp(0, "Europe/Kyiv")

    "running shows each sensor separately with Pause and Stop (4.3, 4.4)" {
        val m = IndicatorMapper.map(SessionState.Running(camera = true, mic = false), emptySet()).shouldNotBeNull()
        m.paused shouldBe false
        m.cameraActive shouldBe true
        m.micActive shouldBe false
        m.primaryAction shouldBe PAUSE
        m.actions shouldBe listOf(PAUSE, STOP)
    }

    "paused shows «На паузе», both sensors inactive, Resume and Stop (4.7)" {
        val paused = SessionState.Paused(SessionState.Running(camera = true, mic = true), since = t0, until = null)
        val m = IndicatorMapper.map(paused, emptySet()).shouldNotBeNull()
        m.paused shouldBe true
        m.cameraActive shouldBe false
        m.micActive shouldBe false
        m.actions shouldBe listOf(RESUME, STOP)
    }

    "paused while sensors are resuming still shows paused (4.7, 3.10)" {
        val resuming = SessionState.Paused(SessionState.Running(true, true), t0, null, resuming = PauseExit.RESUME_PRESSED)
        IndicatorMapper.map(resuming, emptySet()).shouldNotBeNull().primaryAction shouldBe RESUME
    }

    "sensor statuses are passed through" {
        val statuses = setOf(IndicatorStatus.CAMERA_UNAVAILABLE, IndicatorStatus.BATTERY_ECONOMY)
        IndicatorMapper.map(SessionState.Running(camera = false, mic = true), statuses).shouldNotBeNull().statuses shouldBe statuses
    }

    "no indicator outside a session" {
        IndicatorMapper.map(SessionState.Idle, emptySet()).shouldBeNull()
        IndicatorMapper.map(SessionState.Ended(CloseReason.USER_STOP), emptySet()).shouldBeNull()
    }
})
