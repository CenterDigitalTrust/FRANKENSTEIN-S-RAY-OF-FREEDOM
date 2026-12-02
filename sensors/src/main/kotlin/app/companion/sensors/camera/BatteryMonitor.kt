package app.companion.sensors.camera

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import app.companion.core.camera.BatteryEconomy
import app.companion.core.camera.FrameThrottle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Уровень заряда, %, и признак зарядки. */
data class BatteryState(val levelPercent: Int, val charging: Boolean)

/** Источник состояния батареи. */
internal interface BatterySource {
    /** Подписывается на изменения и возвращает текущее состояние, если оно известно. */
    fun register(onChange: (BatteryState) -> Unit): BatteryState?

    /** Отписывается. Можно вызывать повторно. */
    fun unregister()
}

/**
 * Режим экономии заряда (5.6): уровень и зарядка из `ACTION_BATTERY_CHANGED` проходят через
 * гистерезис [BatteryEconomy] (ниже 15 % без зарядки включает, 20 % и выше или зарядка выключает).
 * [frameRate] даёт частоту Кадров для [CameraController.setFrameRate], [economy] даёт статус
 * «экономия заряда» для Индикатора_датчиков.
 */
class BatteryMonitor internal constructor(
    private val source: BatterySource,
    private val normalFps: Int = FrameThrottle.DEFAULT_FPS,
) : AutoCloseable {

    private val lock = Any()
    private val hysteresis = BatteryEconomy()
    private var running = false

    private val _economy = MutableStateFlow(false)
    /** true, пока действует режим экономии: статус «экономия заряда». */
    val economy: StateFlow<Boolean> = _economy.asStateFlow()

    private val _frameRate = MutableStateFlow(normalFps)
    /** Целевая частота Кадров: [normalFps] обычно, [FrameThrottle.ECONOMY_FPS] в экономии. */
    val frameRate: StateFlow<Int> = _frameRate.asStateFlow()

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
        }
        source.register(::onBattery)?.let(::onBattery)
    }

    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
        }
        source.unregister()
    }

    override fun close() = stop()

    private fun onBattery(state: BatteryState) {
        synchronized(lock) {
            if (!running) return
            val active = hysteresis.update(state.levelPercent, state.charging)
            _economy.value = active
            _frameRate.value = hysteresis.frameRate(normalFps)
        }
    }

    companion object {
        fun create(context: Context): BatteryMonitor = BatteryMonitor(AndroidBatterySource(context.applicationContext))
    }
}

/** Состояние из данных `ACTION_BATTERY_CHANGED`; `null`, если уровень неизвестен. */
internal fun batteryStateOf(level: Int, scale: Int, status: Int, plugged: Int): BatteryState? {
    if (level < 0 || scale <= 0) return null
    val percent = (level * 100 / scale).coerceIn(0, 100)
    val charging = plugged != 0 ||
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    return BatteryState(percent, charging)
}

/** Липкая рассылка `ACTION_BATTERY_CHANGED`: текущее значение приходит сразу при регистрации. */
internal class AndroidBatterySource(private val context: Context) : BatterySource {

    private var receiver: BroadcastReceiver? = null

    override fun register(onChange: (BatteryState) -> Unit): BatteryState? {
        unregister()
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                parse(intent)?.let(onChange)
            }
        }
        receiver = r
        // Ниже API 33 AndroidX вызывает вариант без флага.
        val sticky = ContextCompat.registerReceiver(
            context,
            r,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return sticky?.let(::parse)
    }

    override fun unregister() {
        val r = receiver ?: return
        receiver = null
        runCatching { context.unregisterReceiver(r) }
    }

    private fun parse(intent: Intent): BatteryState? = batteryStateOf(
        level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
        scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
        status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
        plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
    )
}
