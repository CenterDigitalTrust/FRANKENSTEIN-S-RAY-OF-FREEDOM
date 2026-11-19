package app.companion.sensors.camera

import app.companion.core.camera.FrameThrottle
import app.companion.sensors.privacy.AnonymizedFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

/** Состояние камеры для Индикатора_датчиков. */
enum class CameraStatus {
    /** Камера выключена: сессии нет или Пауза. */
    OFF,
    /** Кадры поступают. */
    ACTIVE,
    /** Камера занята или недоступна: статус «камера недоступна», повтор каждые 60 с (5.4). */
    UNAVAILABLE,
}

/** Подключение анализа Кадров к камере. */
internal interface CameraBinder<F> {
    /**
     * Подключает камеру и возвращается, когда она открыта. Каждый Кадр передаётся в [sink], который
     * становится владельцем Кадра. [onLost] вызывается, если открытая камера стала недоступна.
     * Бросает исключение, если камера занята или недоступна; при этом освобождает всё, что успело подключить.
     */
    suspend fun bind(sink: (F) -> Unit, onLost: () -> Unit)

    /** Отключает анализ и камеру. Можно вызывать повторно. */
    fun unbind()
}

/**
 * Логика камеры без Android: подключение с повтором каждые [retryDelayMs] (5.4), прореживание
 * Кадров [FrameThrottle] (5.1, 5.6) и передача Кадра только в [anonymize] (6.2).
 *
 * Необработанный Кадр уходит ровно в одно место: в [anonymize] (он становится владельцем Кадра
 * и закрывает его) либо в [release], если Кадр отброшен. Результат анонимизации передаётся в
 * [consumer] и закрывается сразу после него.
 */
internal class CameraCore<F>(
    private val binder: CameraBinder<F>,
    private val anonymize: suspend (F) -> AnonymizedFrame?,
    private val release: (F) -> Unit,
    private val consumer: suspend (AnonymizedFrame) -> Unit,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val retryDelayMs: Long = RETRY_DELAY_MS,
    private val bindTimeoutMs: Long = BIND_TIMEOUT_MS,
) {
    private val _status = MutableStateFlow(CameraStatus.OFF)
    val status: StateFlow<CameraStatus> = _status.asStateFlow()

    private val lock = Any()
    private val throttle = FrameThrottle()
    private val busy = AtomicBoolean(false)

    @Volatile private var enabled = false
    private var generation = 0
    private var connectJob: Job? = null

    /** Текущая целевая частота Кадров, к/с. */
    val frameRate: Int get() = synchronized(lock) { throttle.targetFps }

    /** Включает камеру (начало сессии или конец Паузы). */
    fun start() {
        synchronized(lock) {
            if (enabled) return
            enabled = true
            connect(afterDelay = false)
        }
    }

    /** Выключает камеру и отменяет повтор подключения (Пауза или конец сессии). */
    fun stop() {
        synchronized(lock) {
            if (!enabled) return
            enabled = false
            generation++
            connectJob?.cancel()
            connectJob = null
            _status.value = CameraStatus.OFF
        }
        binder.unbind()
    }

    /** Меняет частоту Кадров: 2 к/с обычно, 1 к/с в режиме экономии (5.6). */
    fun setFrameRate(fps: Int) {
        synchronized(lock) { throttle.setTarget(fps) }
    }

    /** Вызывается под [lock]. */
    private fun connect(afterDelay: Boolean) {
        val gen = ++generation
        connectJob?.cancel()
        connectJob = scope.launch {
            if (afterDelay) delay(retryDelayMs)
            while (true) {
                if (tryBind(gen)) {
                    if (!setStatusIfCurrent(gen, CameraStatus.ACTIVE)) binder.unbind()
                    return@launch
                }
                binder.unbind()
                if (!setStatusIfCurrent(gen, CameraStatus.UNAVAILABLE)) return@launch
                delay(retryDelayMs)
            }
        }
    }

    private suspend fun tryBind(gen: Int): Boolean = try {
        withTimeout(bindTimeoutMs) { binder.bind(::onRawFrame) { onLost(gen) } }
        true
    } catch (e: TimeoutCancellationException) {
        false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Меняет статус, только если попытка [gen] ещё актуальна; под [lock], чтобы не перекрыть OFF после [stop]. */
    private fun setStatusIfCurrent(gen: Int, value: CameraStatus): Boolean = synchronized(lock) {
        if (!enabled || generation != gen) return false
        _status.value = value
        true
    }

    private fun onLost(gen: Int) {
        synchronized(lock) {
            if (!enabled || generation != gen) return
            _status.value = CameraStatus.UNAVAILABLE
            connect(afterDelay = true)
        }
        binder.unbind()
    }

    private fun onRawFrame(frame: F) {
        if (!enabled || !busy.compareAndSet(false, true)) {
            release(frame)
            return
        }
        val accepted = synchronized(lock) { throttle.accept(clock()) }
        if (!accepted) {
            busy.set(false)
            release(frame)
            return
        }
        // ATOMIC: тело запускается даже при отменённой области, поэтому Кадр всегда закрывается.
        scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                anonymize(frame)?.use { consumer(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Кадр отброшен; ни Кадр, ни подробности ошибки не сохраняются (6.2).
            } finally {
                busy.set(false)
            }
        }
    }

    companion object {
        /** Интервал повтора подключения занятой камеры (5.4). */
        const val RETRY_DELAY_MS = 60_000L

        /** Предел ожидания открытия камеры: статус «камера недоступна» не позже 2 с (5.4). */
        const val BIND_TIMEOUT_MS = 1_500L
    }
}
