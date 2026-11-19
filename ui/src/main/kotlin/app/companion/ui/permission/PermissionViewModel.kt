package app.companion.ui.permission

import androidx.lifecycle.ViewModel
import app.companion.core.permission.AppPermission
import app.companion.core.permission.PermissionPlanner
import app.companion.core.permission.PermissionStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Состояние разрешений на момент проверки. [permanentlyDenied] — разрешения, для которых Android
 * больше не показывает системный диалог (2.7).
 */
data class PermissionSnapshot(
    val granted: Set<AppPermission>,
    val permanentlyDenied: Set<AppPermission> = emptySet(),
)

/** Источник состояния разрешений. Реализация для Android — [AndroidPermissionStatus]. */
interface PermissionStatusSource {
    fun snapshot(): PermissionSnapshot

    /**
     * Итог системного диалога. [canAskAgain] — покажет ли Android диалог в следующий раз
     * (`shouldShowRequestPermissionRationale` сразу после отказа).
     */
    fun onDialogResult(permission: AppPermission, granted: Boolean, canAskAgain: Boolean) {}
}

/** Итог запроса разрешений: что выдано и можно ли начать Активную_сессию (2.2–2.4, 2.6). */
data class PermissionOutcome(val camera: Boolean, val microphone: Boolean, val notifications: Boolean) {
    /** Без видимого Индикатора_датчиков сессия не начинается (2.6, 4.9). */
    val notificationsMissing: Boolean get() = !notifications

    /** Нет ни камеры, ни микрофона: сессия невозможна (2.4, 3.8). */
    val noSensors: Boolean get() = !camera && !microphone

    val canStart: Boolean get() = notifications && (camera || microphone)

    /** Сессия только с микрофоном: показать список функций, недоступных без камеры (2.2). */
    val microphoneOnly: Boolean get() = canStart && !camera

    /** Сессия только с камерой: показать список функций, недоступных без микрофона (2.3). */
    val cameraOnly: Boolean get() = canStart && !microphone

    /** Всё выдано: сессия начинается без сообщения. */
    val allGranted: Boolean get() = camera && microphone && notifications

    companion object {
        fun of(granted: Set<AppPermission>) = PermissionOutcome(
            camera = AppPermission.CAMERA in granted,
            microphone = AppPermission.MICROPHONE in granted,
            notifications = AppPermission.NOTIFICATIONS in granted,
        )
    }
}

/**
 * [step] — текущий шаг плана; `null`, когда план пройден и показан [outcome].
 * [dialogLaunched] не даёт запустить системный диалог повторно, например после поворота экрана.
 */
data class PermissionUiState(
    val step: PermissionStep? = null,
    val outcome: PermissionOutcome? = null,
    val dialogLaunched: Boolean = false,
    val started: Boolean = false,
)

/**
 * Экран пояснения разрешений (Требование 2). Исполняет шаги [PermissionPlanner] по порядку:
 * Explain → SystemDialog или Explain → OpenSettings → Recheck. Отказ в системном диалоге не повторяется
 * в рамках одного прохода. После плана показывается итог по свежему состоянию разрешений.
 */
class PermissionViewModel(private val source: PermissionStatusSource) : ViewModel() {
    private var steps: List<PermissionStep> = emptyList()
    private var index = 0

    private val _state = MutableStateFlow(PermissionUiState())
    val state: StateFlow<PermissionUiState> = _state.asStateFlow()

    init {
        val snapshot = source.snapshot()
        steps = PermissionPlanner.plan(snapshot.granted, snapshot.permanentlyDenied)
        publish()
    }

    private val current: PermissionStep? get() = steps.getOrNull(index)

    /** Пользователь прочитал пояснение: дальше системный диалог или переход в настройки. */
    fun onExplained() {
        if (current is PermissionStep.Explain) advance()
    }

    fun onSystemDialogLaunched() {
        if (current is PermissionStep.SystemDialog) _state.value = _state.value.copy(dialogLaunched = true)
    }

    /** Итог одного системного диалога (2.1). */
    fun onSystemDialogResult(permission: AppPermission, granted: Boolean, canAskAgain: Boolean) {
        if (current != PermissionStep.SystemDialog(permission)) return
        source.onDialogResult(permission, granted, canAskAgain)
        advance()
    }

    /** Пользователь открыл страницу разрешений в настройках Android; при возврате — повторная проверка (2.7). */
    fun onSettingsOpened() {
        if (current is PermissionStep.OpenSettings) advance()
    }

    /** «Не сейчас»: пропустить текущее разрешение. */
    fun onSkip() {
        if (current == null) return
        index++
        while (index < steps.size && steps[index] !is PermissionStep.Explain) index++
        publish()
    }

    /**
     * Возврат в приложение. На шаге Recheck и на экране итога состояние разрешений проверяется заново
     * (2.4, 2.6, 2.7): разрешение могли выдать в настройках.
     */
    fun onResumed() {
        when {
            current is PermissionStep.Recheck -> advance()
            current == null -> publish()
        }
    }

    /**
     * Начать Активную_сессию, если это допустимо (2.2, 2.3). При отказе в уведомлениях или в обоих
     * датчиках ничего не происходит (2.4, 2.6). Вызывает [onStart] не больше одного раза.
     */
    fun onStart(onStart: () -> Unit) {
        val s = _state.value
        if (s.started || s.outcome?.canStart != true) return
        _state.value = s.copy(started = true)
        onStart()
    }

    private fun advance() {
        index++
        publish()
    }

    private fun publish() {
        val step = current
        val started = _state.value.started
        _state.value = if (step != null) {
            PermissionUiState(step = step, started = started)
        } else {
            PermissionUiState(outcome = PermissionOutcome.of(source.snapshot().granted), started = started)
        }
    }
}
