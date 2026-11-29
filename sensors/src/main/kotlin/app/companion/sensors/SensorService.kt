package app.companion.sensors

import android.app.Service
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.IBinder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import app.companion.core.model.SignId
import app.companion.core.session.SessionState
import app.companion.core.signs.LoudnessAnalyzer
import app.companion.sensors.camera.BatteryMonitor
import app.companion.sensors.camera.CameraController
import app.companion.sensors.camera.CameraStatus
import app.companion.sensors.labeling.ImageLabelSignSource
import app.companion.sensors.privacy.FaceAnonymizer
import app.companion.sensors.session.BatteryPort
import app.companion.sensors.session.Beeper
import app.companion.sensors.session.CameraPort
import app.companion.sensors.session.SessionController
import app.companion.sensors.session.riskInput
import app.companion.sensors.session.sessionOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Sensor_Service: тонкая оболочка над [SessionController]. Сервис переднего плана с типами
 * camera|microphone, сам себе LifecycleOwner для CameraX. `startForeground` вызывается до захвата (4.2),
 * `deleteIntent` Индикатора и `onDestroy` завершают сессию (4.10). Если процесс убит без `onDestroy`,
 * открытую запись закрывает `SessionStore.closeOpenRecordsAfterCrash` при следующем запуске (5.5).
 */
class SensorService : Service(), LifecycleOwner {

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private lateinit var controller: SessionController
    private lateinit var cameraScope: CoroutineScope
    private lateinit var anonymizer: FaceAnonymizer
    private lateinit var labels: ImageLabelSignSource
    private lateinit var camera: CameraController
    private lateinit var battery: BatteryMonitor
    private var tone: ToneGenerator? = null
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        val deps = SensorServiceDependencies.get()
        // Каналы Тихих_уведомлений_подсказки до первой Подсказки сессии (конфликт 10).
        deps.ensurePromptChannels(this)
        val main = mainExecutor.asCoroutineDispatcher()
        val appJob = deps.applicationScope.coroutineContext[Job]
        // Кадры анонимизируются и размечаются вне главного потока.
        cameraScope = CoroutineScope(SupervisorJob(appJob) + Dispatchers.Default)
        anonymizer = FaceAnonymizer.create()
        labels = ImageLabelSignSource.create(deps.signConfig)
        camera = CameraController.create(this, this, anonymizer, cameraScope) { frame -> labels.detect(frame) }
        battery = BatteryMonitor.create(this)

        val cameraPort = object : CameraPort {
            override val status: StateFlow<CameraStatus> get() = camera.status
            override val signs: Flow<Set<SignId>> get() = labels.signs
            override fun start() = camera.start()
            override fun stop() = camera.stop()
            override fun setFrameRate(fps: Int) = camera.setFrameRate(fps)
        }
        val batteryPort = object : BatteryPort {
            override val economy: StateFlow<Boolean> get() = battery.economy
            override val frameRate: StateFlow<Int> get() = battery.frameRate
            override fun start() = battery.start()
            override fun stop() = battery.stop()
        }
        controller = SessionController(
            camera = cameraPort,
            battery = batteryPort,
            speech = deps.speech,
            indicator = SensorIndicator(this, deps),
            beeper = Beeper { beep() },
            recorder = deps.recorder,
            // Подсказки Risk_Agent идут только через PrivatePromptOutput, не в VoiceOutput напрямую (8.1, 8.3).
            risk = deps.riskInput(deps.clock, deps::riskAgent),
            // PrivateAudioRoute и LockStateMonitor на время Активной_сессии (8.4, 8.11, 8.14).
            privateOutput = deps.sessionOutput(),
            window = deps.signWindow,
            loudness = LoudnessAnalyzer(deps.signConfig.loudness, deps.clock),
            reminders = deps.reminders,
            messages = deps.messages,
            clock = deps.clock,
            scope = CoroutineScope(deps.applicationScope.coroutineContext + main),
            language = deps::language,
            startConditions = deps::startConditions,
            onFinished = { stopSelf(lastStartId) },
        )
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val minutes = intent?.takeIf { it.hasExtra(ServiceActions.EXTRA_PAUSE_MINUTES) }
            ?.getLongExtra(ServiceActions.EXTRA_PAUSE_MINUTES, 0)
        val command = ServiceActions.parse(intent?.action, minutes)
        if (command == null) {
            val state = controller.state.value
            if (state !is SessionState.Running && state !is SessionState.Paused) stopSelf(startId)
        } else {
            controller.submit(command)
        }
        // Без перезапуска системой: прерванная сессия закрывается «прервано системой» (5.5).
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        controller.shutdown()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        camera.close()
        battery.close()
        labels.close()
        anonymizer.close()
        cameraScope.cancel()
        tone?.release()
        tone = null
        super.onDestroy()
    }

    /** Короткий сигнал возобновления, 300 мс (3.6). */
    private fun beep() {
        val generator = tone ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, TONE_VOLUME).also { tone = it }
        generator.startTone(ToneGenerator.TONE_PROP_BEEP, BEEP_MS)
    }

    private companion object {
        const val TONE_VOLUME = 80
        const val BEEP_MS = 300
    }
}
