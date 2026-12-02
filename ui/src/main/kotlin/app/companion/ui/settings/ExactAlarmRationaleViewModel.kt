package app.companion.ui.settings

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Разрешение на Точный_будильник на устройстве. Держит только контекст приложения.
 * На API 30 разрешения нет и точный будильник доступен всегда: `true`, поэтому экран пояснения и
 * предупреждение 12.24 не показываются (12.26, Д14).
 */
class AndroidExactAlarmAccess(context: Context) : ExactAlarmAccess {
    private val alarms = context.applicationContext.getSystemService(AlarmManager::class.java)

    override fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return alarms?.canScheduleExactAlarms() ?: false
    }
}

/**
 * Системная страница «Будильники и напоминания» для Companion_App (12.23). Есть только на API 31+;
 * на API 30 экран пояснения не открывается, а запасной вариант — страница приложения в настройках.
 */
fun exactAlarmSettingsIntent(context: Context): Intent {
    val uri = Uri.fromParts("package", context.packageName, null)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
    }
}

data class ExactAlarmRationaleUiState(
    val allowed: Boolean,
    /** Системную страницу открыть не удалось. */
    val openFailed: Boolean = false,
)

/**
 * Экран пояснения перед запросом разрешения на Точный_будильник (12.23). После возврата со
 * системной страницы разрешение проверяется снова; если оно выдано, план напоминаний пересчитывается.
 */
class ExactAlarmRationaleViewModel(
    private val access: ExactAlarmAccess,
    private val reminders: ReminderReplanner,
) : ViewModel() {
    private val _state = MutableStateFlow(ExactAlarmRationaleUiState(allowed = check()))
    val state: StateFlow<ExactAlarmRationaleUiState> = _state.asStateFlow()

    fun onResumed() {
        val allowed = check()
        val granted = allowed && !_state.value.allowed
        _state.update { it.copy(allowed = allowed) }
        if (granted) {
            viewModelScope.launch {
                try {
                    reminders.replan()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // План пересчитается при следующем запуске Companion_App.
                }
            }
        }
    }

    fun onOpenFailed() = _state.update { it.copy(openFailed = true) }

    private fun check(): Boolean = try {
        access.canScheduleExactAlarms()
    } catch (e: Exception) {
        false
    }
}
