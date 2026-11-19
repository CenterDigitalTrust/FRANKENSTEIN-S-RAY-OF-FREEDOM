package app.companion.sensors.camera

import android.content.Context
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import app.companion.sensors.privacy.AnonymizedFrame
import app.companion.sensors.privacy.FaceAnonymizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Камера Активной_сессии: CameraX ImageAnalysis задней камеры с `STRATEGY_KEEP_ONLY_LATEST`,
 * привязанный к LifecycleOwner сервиса. Кадры прореживаются до 2 к/с (1 к/с в экономии) и
 * передаются только в [FaceAnonymizer]; дальше уходит лишь [AnonymizedFrame] (6.2).
 * Если камера занята или недоступна, [status] становится [CameraStatus.UNAVAILABLE] не позже 2 с,
 * подключение повторяется каждые 60 с до успеха или [stop] (5.4).
 */
class CameraController internal constructor(
    private val core: CameraCore<ImageProxy>,
    private val onClose: () -> Unit,
) : AutoCloseable {

    val status: StateFlow<CameraStatus> get() = core.status

    /** Текущая целевая частота Кадров, к/с. */
    val frameRate: Int get() = core.frameRate

    /** Включает камеру: начало сессии или конец Паузы. */
    fun start() = core.start()

    /** Выключает камеру: Пауза или конец сессии. */
    fun stop() = core.stop()

    /** Частота Кадров из [BatteryMonitor.frameRate] (5.6). */
    fun setFrameRate(fps: Int) = core.setFrameRate(fps)

    override fun close() {
        core.stop()
        onClose()
    }

    companion object {
        /**
         * [consumer] получает каждый анонимизированный Кадр (обычно `ImageLabelSignSource::detect`);
         * Кадр закрывается сразу после возврата из [consumer].
         */
        fun create(
            context: Context,
            lifecycleOwner: LifecycleOwner,
            anonymizer: FaceAnonymizer,
            scope: CoroutineScope,
            consumer: suspend (AnonymizedFrame) -> Unit,
        ): CameraController {
            val executor = Executors.newSingleThreadExecutor()
            val binder = AndroidCameraBinder(context.applicationContext, lifecycleOwner, executor)
            val core = CameraCore(
                binder = binder,
                anonymize = anonymizer::anonymize,
                release = ImageProxy::close,
                consumer = consumer,
                scope = scope,
                clock = SystemClock::elapsedRealtime,
            )
            return CameraController(core) { executor.shutdown() }
        }
    }
}

/** CameraX: ImageAnalysis задней камеры; ждёт открытия камеры или ошибки. */
internal class AndroidCameraBinder(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val analysisExecutor: ExecutorService,
) : CameraBinder<ImageProxy> {

    private val mainExecutor = context.mainExecutor
    private val main = mainExecutor.asCoroutineDispatcher()

    // Доступ только с главного потока.
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var stateSource: LiveData<CameraState>? = null
    private var stateObserver: Observer<CameraState>? = null

    override suspend fun bind(sink: (ImageProxy) -> Unit, onLost: () -> Unit) = withContext(main) {
        try {
            val provider = awaitProvider()
            ensureActive()
            unbindNow()
            val selector = CameraSelector.DEFAULT_BACK_CAMERA
            check(provider.hasCamera(selector)) { "no back camera" }
            val useCase = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            useCase.setAnalyzer(analysisExecutor) { image -> sink(image) }
            this@AndroidCameraBinder.provider = provider
            analysis = useCase
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, useCase)

            val opened = CompletableDeferred<Unit>()
            val observer = Observer<CameraState> { state ->
                val failed = state.error != null || (opened.isCompleted && state.type == CameraState.Type.PENDING_OPEN)
                when {
                    !opened.isCompleted && state.error != null ->
                        opened.completeExceptionally(IllegalStateException("camera unavailable"))
                    !opened.isCompleted && state.type == CameraState.Type.OPEN -> opened.complete(Unit)
                    opened.isCompleted && failed -> onLost()
                }
            }
            stateSource = camera.cameraInfo.cameraState
            stateObserver = observer
            camera.cameraInfo.cameraState.observeForever(observer)
            opened.await()
        } catch (e: Throwable) {
            unbindNow()
            throw e
        }
    }

    override fun unbind() {
        mainExecutor.execute { unbindNow() }
    }

    private suspend fun awaitProvider(): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching { future.get() }
                .onSuccess { cont.resume(it) }
                .onFailure { cont.resumeWithException(it) }
        }, mainExecutor)
    }

    private fun unbindNow() {
        val observer = stateObserver
        if (observer != null) stateSource?.removeObserver(observer)
        stateObserver = null
        stateSource = null
        analysis?.let { useCase ->
            useCase.clearAnalyzer()
            provider?.unbind(useCase)
        }
        analysis = null
    }
}
