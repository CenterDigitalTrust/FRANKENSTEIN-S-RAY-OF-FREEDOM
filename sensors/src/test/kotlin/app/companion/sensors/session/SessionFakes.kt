package app.companion.sensors.session

import app.companion.core.model.Language
import app.companion.core.model.SignId
import app.companion.core.record.OpenRecordHeader
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.SaveResult
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionRecorder
import app.companion.core.record.SessionStore
import app.companion.core.record.header
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderKeyAt
import app.companion.core.session.IndicatorModel
import app.companion.core.session.Sensor
import app.companion.core.session.SessionEvent
import app.companion.core.session.SessionMessage
import app.companion.core.signs.LoudnessAnalyzer
import app.companion.core.signs.LoudnessConfig
import app.companion.core.signs.SignWindow
import app.companion.core.speech.SpeechEngine
import app.companion.core.speech.SpeechStatus
import app.companion.core.time.Clock
import app.companion.sensors.camera.CameraStatus
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope

internal val START: Instant = Instant.parse("2024-05-01T08:00:00Z")

/** Часы на виртуальном времени теста. */
internal class VirtualClock(private val scope: TestScope) : Clock {
    override fun now(): Instant = START.plusMillis(scope.testScheduler.currentTime)
    override fun zone(): ZoneId = ZoneId.of("Europe/Kyiv")
}

internal class FakeCamera(private val log: MutableList<String>) : CameraPort {
    var available = true
    val frameRates = mutableListOf<Int>()
    override val status = MutableStateFlow(CameraStatus.OFF)
    override val signs = MutableSharedFlow<Set<SignId>>(extraBufferCapacity = 16)
    override fun start() {
        log += "camera.start"
        status.value = if (available) CameraStatus.ACTIVE else CameraStatus.UNAVAILABLE
    }
    override fun stop() {
        log += "camera.stop"
        status.value = CameraStatus.OFF
    }
    override fun setFrameRate(fps: Int) {
        frameRates += fps
    }
}

internal class FakeBattery : BatteryPort {
    override val economy = MutableStateFlow(false)
    override val frameRate = MutableStateFlow(2)
    var running = false
    override fun start() { running = true }
    override fun stop() { running = false }
}

internal class FakeSpeech(private val log: MutableList<String>) : SpeechEngine {
    override val fragments = MutableSharedFlow<String>(extraBufferCapacity = 16)
    override val rms = MutableSharedFlow<Float>(extraBufferCapacity = 16)
    override val status = MutableStateFlow(SpeechStatus.PAUSED)
    override fun start(language: Language) {
        log += "mic.start"
        status.value = SpeechStatus.ACTIVE
    }
    override fun pause() {
        status.value = SpeechStatus.PAUSED
    }
    override fun stop() {
        log += "mic.stop"
        status.value = SpeechStatus.PAUSED
    }
}

internal class FakeIndicator(private val log: MutableList<String>) : IndicatorPort {
    var allowed = true
    val models = mutableListOf<IndicatorModel>()
    var removed = 0
    override fun show(model: IndicatorModel, sensors: Set<Sensor>): Boolean {
        log += "indicator.show"
        if (allowed) models += model
        return allowed
    }
    override fun update(model: IndicatorModel) {
        models += model
    }
    override fun remove() {
        log += "indicator.remove"
        removed++
    }
}

internal class FakeRisk : RiskInput {
    val signs = mutableListOf<Set<SignId>>()
    val transcripts = mutableListOf<String>()
    override suspend fun onSigns(signs: Set<SignId>) {
        this.signs += signs
    }
    override suspend fun onTranscript(fragment: String) {
        transcripts += fragment
    }
}

internal class FakePrivateOutput(private val log: MutableList<String>) : PrivateOutputPort {
    var running = false
    override fun start() {
        log += "private.start"
        running = true
    }
    override fun stop() {
        log += "private.stop"
        running = false
    }
}

internal class FakeReminders : SessionReminders {
    override val nextPlanned = MutableStateFlow<ReminderKeyAt?>(null)
    val fired = mutableListOf<ReminderKey>()
    override suspend fun fire(key: ReminderKey): Boolean {
        fired += key
        return true
    }
}

/** Хранилище в памяти: сохранённые записи и журнал. */
internal class FakeStore(private val log: MutableList<String>) : SessionStore {
    val saved = mutableListOf<SessionRecord>()
    val journal = mutableListOf<RecordEvent>()
    override suspend fun upsert(record: SessionRecord): SaveResult {
        log += "record.save"
        saved += record
        return SaveResult.Saved
    }
    override suspend fun beginJournal(header: OpenRecordHeader) {
        log += "record.open"
    }
    override suspend fun journal(event: RecordEvent, recordId: RecordId) {
        journal += event
    }
    override suspend fun closeOpenRecordsAfterCrash(now: Instant): List<RecordId> = emptyList()
    override suspend fun list(): List<RecordHeader> = saved.map { it.header() }
    override suspend fun get(id: RecordId): SessionRecord? = saved.lastOrNull { it.id == id }
    override suspend fun delete(id: RecordId) { saved.removeAll { it.id == id } }
    override suspend fun deleteAll() = saved.clear()
    override suspend fun deleteOlderThan(cutoff: Instant): Int = 0
    override suspend fun range(from: Instant, to: Instant): List<SessionRecord> = emptyList()
}

internal val LOUD = SignId("loud_voices")

/** [SessionController] на виртуальном времени с подделками всех соавторов. */
internal class Rig(val test: TestScope) {
    val log = mutableListOf<String>()
    val clock = VirtualClock(test)
    val camera = FakeCamera(log)
    val battery = FakeBattery()
    val speech = FakeSpeech(log)
    val indicator = FakeIndicator(log)
    val store = FakeStore(log)
    val risk = FakeRisk()
    val privateOutput = FakePrivateOutput(log)
    val reminders = FakeReminders()
    val window = SignWindow(clock = clock)
    val messages = mutableListOf<Pair<SessionMessage, Sensor?>>()
    var beeps = 0
    var finished = 0
    var conditions = SessionEvent.Start(cameraAvailable = true, micAvailable = true, consentValid = true, notificationsAllowed = true)

    val controller = SessionController(
        camera = camera,
        battery = battery,
        speech = speech,
        indicator = indicator,
        beeper = { beeps++ },
        recorder = SessionRecorder(store, clock, sleeper = {}, newId = { RecordId("r1") }),
        risk = risk,
        privateOutput = privateOutput,
        window = window,
        loudness = LoudnessAnalyzer(LoudnessConfig(LOUD, thresholdDb = 70f, minDurationMs = 0), clock),
        reminders = reminders,
        messages = { m, s -> messages += m to s },
        clock = clock,
        scope = test.backgroundScope,
        language = { Language("en") },
        startConditions = { conditions },
        onFinished = { finished++ },
    )

    fun send(command: app.companion.sensors.ServiceCommand) {
        controller.submit(command)
        test.testScheduler.runCurrent()
    }

    fun advance(ms: Long) {
        test.testScheduler.advanceTimeBy(ms)
        test.testScheduler.runCurrent()
    }
}
