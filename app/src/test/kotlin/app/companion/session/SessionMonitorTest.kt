package app.companion.session

import app.companion.core.session.IndicatorAction
import app.companion.core.session.IndicatorModel
import app.companion.ui.home.SessionStatus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first

private fun model(paused: Boolean) = IndicatorModel(
    paused = paused,
    cameraActive = !paused,
    micActive = !paused,
    primaryAction = if (paused) IndicatorAction.RESUME else IndicatorAction.PAUSE,
    statuses = emptySet(),
)

class SessionMonitorTest : FunSpec({
    test("session status follows the sensor indicator") {
        SessionMonitor.statusOf(null) shouldBe SessionStatus.IDLE
        SessionMonitor.statusOf(model(paused = false)) shouldBe SessionStatus.RUNNING
        SessionMonitor.statusOf(model(paused = true)) shouldBe SessionStatus.PAUSED
    }

    test("indicator updates reach the status flow; removal returns to idle") {
        val monitor = SessionMonitor()
        monitor.onIndicator(model(paused = true))
        monitor.status.first() shouldBe SessionStatus.PAUSED
        monitor.onIndicator(null)
        monitor.status.first() shouldBe SessionStatus.IDLE
    }
})
