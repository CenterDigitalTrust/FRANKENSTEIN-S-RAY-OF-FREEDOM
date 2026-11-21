package app.companion.ui.session

import app.companion.core.session.IndicatorMapper
import app.companion.core.session.IndicatorModel
import app.companion.core.session.IndicatorStatus
import app.companion.core.session.PauseDuration
import app.companion.core.session.Sensor
import app.companion.core.session.SessionEffect
import app.companion.core.session.SessionMessage
import app.companion.core.session.SessionState
import app.companion.core.speech.SpeechStatus
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class SessionViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    class RecordingControls : SessionControls {
        val calls = mutableListOf<String>()
        override fun pause() { calls += "pause" }
        override fun pauseFor(duration: PauseDuration) { calls += "pause-${duration.minutes}" }
        override fun resume() { calls += "resume" }
        override fun stop() { calls += "stop" }
    }

    val running = SessionState.Running(camera = true, mic = false)
    val paused = SessionState.Paused(
        before = running,
        since = Timestamp.of(Instant.parse("2026-10-30T10:00:00Z"), ZoneId.of("Europe/Kyiv")),
        until = null,
    )

    class Fixture(model: IndicatorModel?) {
        val indicator = MutableStateFlow(model)
        val speech = MutableStateFlow(SpeechStatus.ACTIVE)
        val noTts = MutableStateFlow(false)
        val messages = MutableSharedFlow<SessionEffect.ShowMessage>()
        val controls = RecordingControls()
        val vm = SessionViewModel(indicator, speech, noTts, messages, controls)
    }

    test("running session shows sensors, pause options and stop") {
        val f = Fixture(IndicatorMapper.map(running, emptySet()))
        val s = f.vm.state.value
        s.active shouldBe true
        s.paused shouldBe false
        s.cameraActive shouldBe true
        s.micActive shouldBe false
        s.buttons shouldContainExactly listOf(
            SessionButton.PAUSE, SessionButton.PAUSE_15, SessionButton.PAUSE_30, SessionButton.PAUSE_60, SessionButton.STOP,
        )
    }

    test("paused session shows «На паузе», sensors off, continue and stop (4.7)") {
        val f = Fixture(IndicatorMapper.map(paused, emptySet()))
        val s = f.vm.state.value
        s.paused shouldBe true
        s.cameraActive shouldBe false
        s.micActive shouldBe false
        s.buttons shouldContainExactly listOf(SessionButton.RESUME, SessionButton.STOP)
    }

    test("no session: no buttons and no statuses") {
        val f = Fixture(null)
        f.speech.value = SpeechStatus.UNAVAILABLE_LANGUAGE
        val s = f.vm.state.value
        s.active shouldBe false
        s.buttons.shouldBeEmpty()
        s.statuses.shouldBeEmpty()
    }

    test("buttons invoke callbacks; buttons not shown are ignored") {
        val f = Fixture(IndicatorMapper.map(running, emptySet()))
        f.vm.onButton(SessionButton.PAUSE)
        f.vm.onButton(SessionButton.PAUSE_15)
        f.vm.onButton(SessionButton.PAUSE_30)
        f.vm.onButton(SessionButton.PAUSE_60)
        f.vm.onButton(SessionButton.RESUME)
        f.vm.onButton(SessionButton.STOP)
        f.controls.calls shouldContainExactly listOf("pause", "pause-15", "pause-30", "pause-60", "stop")

        f.controls.calls.clear()
        f.indicator.value = IndicatorMapper.map(paused, emptySet())
        f.vm.onButton(SessionButton.PAUSE)
        f.vm.onButton(SessionButton.RESUME)
        f.vm.onButton(SessionButton.STOP)
        f.controls.calls shouldContainExactly listOf("resume", "stop")
    }

    test("indicator, speech and TTS statuses are mapped in a fixed order") {
        val f = Fixture(IndicatorMapper.map(running, setOf(IndicatorStatus.BATTERY_ECONOMY, IndicatorStatus.CAMERA_UNAVAILABLE)))
        f.speech.value = SpeechStatus.TEMPORARILY_UNAVAILABLE
        f.noTts.value = true
        f.vm.state.value.statuses shouldContainExactly listOf(
            SessionStatusNote.CAMERA_UNAVAILABLE,
            SessionStatusNote.BATTERY_ECONOMY,
            SessionStatusNote.VOICE_TEMPORARILY_UNAVAILABLE,
            SessionStatusNote.TEXT_PROMPTS,
        )

        f.speech.value = SpeechStatus.UNAVAILABLE_LANGUAGE
        f.noTts.value = false
        f.vm.state.value.statuses shouldContainExactly listOf(
            SessionStatusNote.CAMERA_UNAVAILABLE,
            SessionStatusNote.BATTERY_ECONOMY,
            SessionStatusNote.VOICE_UNAVAILABLE_LANGUAGE,
        )
    }

    test("busy microphone from indicator or speech engine shows one «микрофон недоступен»") {
        val f = Fixture(IndicatorMapper.map(running, setOf(IndicatorStatus.MIC_UNAVAILABLE)))
        f.speech.value = SpeechStatus.MIC_BUSY
        f.vm.state.value.statuses shouldContainExactly listOf(SessionStatusNote.MIC_UNAVAILABLE)
    }

    test("message codes map to notices") {
        SessionNotice.of(SessionMessage.CONSENT_REQUIRED, null) shouldBe SessionNotice.CONSENT_REQUIRED
        SessionNotice.of(SessionMessage.NOTIFICATIONS_REQUIRED, null) shouldBe SessionNotice.NOTIFICATIONS_REQUIRED
        SessionNotice.of(SessionMessage.NO_SENSORS_AVAILABLE, null) shouldBe SessionNotice.NO_SENSORS
        SessionNotice.of(SessionMessage.SENSOR_UNAVAILABLE, Sensor.CAMERA) shouldBe SessionNotice.NO_CAMERA
        SessionNotice.of(SessionMessage.SENSOR_UNAVAILABLE, Sensor.MIC) shouldBe SessionNotice.NO_MIC
        SessionNotice.of(SessionMessage.SENSOR_REVOKED, Sensor.CAMERA) shouldBe SessionNotice.CAMERA_REVOKED
        SessionNotice.of(SessionMessage.SENSOR_REVOKED, Sensor.MIC) shouldBe SessionNotice.MIC_REVOKED
        SessionNotice.of(SessionMessage.ALL_SENSORS_REVOKED, null) shouldBe SessionNotice.ALL_REVOKED
        SessionNotice.of(SessionMessage.RESUME_FAILED, Sensor.CAMERA) shouldBe SessionNotice.RESUME_FAILED_CAMERA
        SessionNotice.of(SessionMessage.RESUME_FAILED, Sensor.MIC) shouldBe SessionNotice.RESUME_FAILED_MIC
        SessionNotice.of(SessionMessage.SENSOR_UNAVAILABLE, null).shouldBeNull()
    }

    test("messages stay until dismissed and are not duplicated (2.2, 2.3)") {
        val f = Fixture(IndicatorMapper.map(running, emptySet()))
        f.messages.emit(SessionEffect.ShowMessage(SessionMessage.SENSOR_UNAVAILABLE, Sensor.MIC))
        f.messages.emit(SessionEffect.ShowMessage(SessionMessage.RESUME_FAILED, Sensor.CAMERA))
        f.messages.emit(SessionEffect.ShowMessage(SessionMessage.SENSOR_UNAVAILABLE, Sensor.MIC))
        f.vm.state.value.notices shouldContainExactly listOf(SessionNotice.NO_MIC, SessionNotice.RESUME_FAILED_CAMERA)

        f.indicator.value = null
        f.vm.state.value.notices shouldContainExactly listOf(SessionNotice.NO_MIC, SessionNotice.RESUME_FAILED_CAMERA)

        f.vm.onDismissNotice(SessionNotice.NO_MIC)
        f.vm.state.value.notices shouldContainExactly listOf(SessionNotice.RESUME_FAILED_CAMERA)
    }
})
