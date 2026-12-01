package app.companion.ui.keys

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.ui.settings.DataEraser
import app.companion.ui.settings.SessionStopper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Можно ли прочитать сохранённые Записи_сессий (15.11). `:app` реализует проверку пробной расшифровкой
 * записи из Session_Store: `false`, если ключ шифрования Android Keystore недоступен или недействителен.
 * Если записей нет, проверка возвращает `true`. Проверка ничего не удаляет и не меняет.
 */
fun interface RecordsReadability {
    suspend fun readable(): Boolean
}

data class KeyUnavailableUiState(
    /** Идёт проверка записей. */
    val checking: Boolean = true,
    /** Сохранённые записи нельзя прочитать: показывается сообщение 15.11. */
    val unreadable: Boolean = false,
    /** Открыт диалог подтверждения «Удалить все данные» (15.6). */
    val confirmDeleteAll: Boolean = false,
    val erasing: Boolean = false,
    /** «Удалить все данные» не выполнено; можно повторить. */
    val deleteFailed: Boolean = false,
)

/**
 * Экран «Сохранённые записи нельзя прочитать» (15.11). Проверяет записи через [readability] при создании.
 * Записи удаляются только после подтверждения в диалоге: [onRequestDeleteAll], затем [onConfirmDeleteAll]
 * вызывает [DataEraser.deleteAllData] (15.6). Перед удалением Sensor_Service останавливается, как в настройках.
 * Ошибка самой проверки не считается недоступным ключом: тогда экран не показывается, а ошибки чтения
 * показывают экраны записей.
 */
class KeyUnavailableViewModel(
    private val readability: RecordsReadability,
    private val eraser: DataEraser,
    private val sessionStopper: SessionStopper,
) : ViewModel() {

    private val _state = MutableStateFlow(KeyUnavailableUiState())
    val state: StateFlow<KeyUnavailableUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val readable = try {
                readability.readable()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                true
            }
            _state.update { it.copy(checking = false, unreadable = !readable) }
        }
    }

    fun onRequestDeleteAll() {
        _state.update { s -> if (s.unreadable && !s.erasing) s.copy(confirmDeleteAll = true) else s }
    }

    /** Отмена: записи и остальные данные остаются без изменений (15.11). */
    fun onCancelDeleteAll() {
        _state.update { it.copy(confirmDeleteAll = false) }
    }

    /** После подтверждения удаляет все данные; при успехе вызывает [onDeleted] (переход к первому запуску). */
    fun onConfirmDeleteAll(onDeleted: () -> Unit) {
        val s = _state.value
        if (!s.confirmDeleteAll || s.erasing) return
        _state.update { it.copy(confirmDeleteAll = false, erasing = true, deleteFailed = false) }
        try {
            sessionStopper.stop()
        } catch (e: Exception) {
            // Сервис не запущен или не ответил: удаление всё равно выполняется.
        }
        viewModelScope.launch {
            val ok = try {
                eraser.deleteAllData()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            _state.update { it.copy(erasing = false, deleteFailed = !ok) }
            if (ok) onDeleted()
        }
    }

    fun onDismissFailure() {
        _state.update { it.copy(deleteFailed = false) }
    }
}
