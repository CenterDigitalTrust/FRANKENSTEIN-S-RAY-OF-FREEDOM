package app.companion.speech

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Состояние блокировки экрана для Тихих_уведомлений_подсказки (8.11, 8.14, конфликт 9). */
interface LockWatch {
    /** Текущее состояние, прочитанное у системы сейчас. */
    fun lockedNow(): Boolean

    /** Начинает следить; [onChange] вызывается на главном потоке при каждой смене состояния. Повторный вызов заменяет [onChange]. */
    fun start(onChange: (locked: Boolean) -> Unit)

    fun stop()
}

/** «Заблокировано» = экран под keyguard или выключен (конфликт 9). */
fun isLocked(keyguardLocked: Boolean, interactive: Boolean): Boolean = keyguardLocked || !interactive

/**
 * Состояние после рассылки [action]: `ACTION_SCREEN_OFF` — всегда заблокировано; `ACTION_SCREEN_ON` и
 * `ACTION_USER_PRESENT` — по [isLocked]: экран, включённый без снятия keyguard, остаётся заблокированным.
 */
fun lockedAfter(action: String?, keyguardLocked: Boolean, interactive: Boolean): Boolean =
    action == Intent.ACTION_SCREEN_OFF || isLocked(keyguardLocked, interactive)

/**
 * [LockWatch] на `KeyguardManager.isKeyguardLocked()` и `PowerManager.isInteractive()` с динамическими
 * приёмниками `ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON` и `ACTION_USER_PRESENT`: эти рассылки получателям
 * из манифеста не доставляются. Приёмник зарегистрирован только между [start] и [stop];
 * [AndroidSilentPromptNotifier] держит его, пока есть активные уведомления Подсказок.
 */
class LockStateMonitor(context: Context) : LockWatch {
    private val appContext = context.applicationContext
    private val keyguard = appContext.getSystemService(KeyguardManager::class.java)
    private val power = appContext.getSystemService(PowerManager::class.java)

    private val _locked = MutableStateFlow(lockedNow())
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var onChange: ((Boolean) -> Unit)? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            update(lockedAfter(intent.action, keyguard.isKeyguardLocked, power.isInteractive))
        }
    }

    override fun lockedNow(): Boolean = isLocked(keyguard.isKeyguardLocked, power.isInteractive)

    @Synchronized
    override fun start(onChange: (locked: Boolean) -> Unit) {
        val registered = this.onChange != null
        this.onChange = onChange
        _locked.value = lockedNow()
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        // Системные рассылки доставляются и незаэкспортированному приёмнику; обработка на главном потоке.
        // Ниже API 33 AndroidX вызывает вариант без флага.
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    @Synchronized
    override fun stop() {
        if (onChange == null) return
        onChange = null
        appContext.unregisterReceiver(receiver)
    }

    private fun update(locked: Boolean) {
        val listener = synchronized(this) {
            if (_locked.value == locked) return
            _locked.value = locked
            onChange
        }
        listener?.invoke(locked)
    }
}
