package app.companion.sensors

import app.companion.core.session.IndicatorAction
import app.companion.core.session.IndicatorModel
import app.companion.core.session.IndicatorStatus
import app.companion.core.session.PauseDuration
import app.companion.core.session.SessionEvent
import app.companion.sensors.session.IndicatorContentBuilder
import app.companion.sensors.session.IndicatorStrings
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class ServiceActionsTest : FunSpec({

    test("actions parse into commands and events") {
        ServiceActions.parse(ServiceActions.START, null) shouldBe ServiceCommand.Start
        ServiceActions.parse(ServiceActions.PAUSE, null)?.toEvent() shouldBe SessionEvent.Pause
        ServiceActions.parse(ServiceActions.RESUME, null)?.toEvent() shouldBe SessionEvent.Resume
        ServiceActions.parse(ServiceActions.STOP, null)?.toEvent() shouldBe SessionEvent.Stop
        ServiceActions.parse(ServiceActions.INDICATOR_DISMISSED, null)?.toEvent() shouldBe SessionEvent.IndicatorGone
        PauseDuration.entries.forEach { d ->
            ServiceActions.parse(ServiceActions.PAUSE_FOR, d.minutes) shouldBe ServiceCommand.PauseFor(d)
        }
    }

    test("unknown action or pause length is rejected") {
        ServiceActions.parse("other", null) shouldBe null
        ServiceActions.parse(null, null) shouldBe null
        ServiceActions.parse(ServiceActions.PAUSE_FOR, 45) shouldBe null
        ServiceActions.parse(ServiceActions.PAUSE_FOR, null) shouldBe null
    }

    test("indicator content shows each sensor, statuses and paused buttons") {
        val strings = IndicatorStrings(
            title = "On", pausedTitle = "Paused", cameraOn = "cam on", cameraOff = "cam off",
            micOn = "mic on", micOff = "mic off", cameraUnavailable = "cam n/a", micUnavailable = "mic n/a",
            batteryEconomy = "eco", pause = "Pause", resume = "Resume", stop = "Stop",
        )
        val running = IndicatorModel(
            paused = false, cameraActive = false, micActive = true, primaryAction = IndicatorAction.PAUSE,
            statuses = setOf(IndicatorStatus.CAMERA_UNAVAILABLE, IndicatorStatus.BATTERY_ECONOMY),
        )
        val content = IndicatorContentBuilder.build(running, strings)
        content.title shouldBe "On"
        content.text shouldBe "cam off · mic on · cam n/a · eco"
        content.actions shouldContainExactly listOf(IndicatorAction.PAUSE, IndicatorAction.STOP)

        val paused = running.copy(paused = true, micActive = false, primaryAction = IndicatorAction.RESUME, statuses = emptySet())
        val p = IndicatorContentBuilder.build(paused, strings)
        p.title shouldBe "Paused"
        p.text shouldBe "cam off · mic off"
        p.actions.map(strings::label) shouldContainExactly listOf("Resume", "Stop")
    }
})
