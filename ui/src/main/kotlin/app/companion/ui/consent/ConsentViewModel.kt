package app.companion.ui.consent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.consent.ConsentPolicy
import app.companion.core.consent.ConsentState
import app.companion.core.model.Language
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Что Пользователь подтвердил на экране согласия. */
data class ConsentDecision(
    val textVersion: String,
    val language: Language,
    val openAi: Boolean,
    val curatorNotify: Boolean,
)

/**
 * Фиксирует согласие (1.5, 1.13). Возвращает `false`, если сохранить не удалось (1.6).
 * Реализация — `ConsentRepository` (задачи 20.4, 27.1).
 */
fun interface ConsentSink {
    suspend fun confirm(decision: ConsentDecision): Boolean
}

data class ConsentUiState(
    val language: Language,
    val textVersion: String,
    /** Отметка согласия: при каждом показе экрана снята (1.2). */
    val checked: Boolean = false,
    /** Согласие_на_OpenAI: выключено по умолчанию (1.11). */
    val openAi: Boolean = false,
    /** Согласие_на_уведомление_куратора: выключено по умолчанию (1.11). */
    val curatorNotify: Boolean = false,
    val saving: Boolean = false,
    /** Последняя попытка сохранить согласие не удалась (1.6). */
    val saveFailed: Boolean = false,
) {
    /** Кнопка подтверждения активна только при поставленной отметке (1.3). */
    val confirmEnabled: Boolean get() = ConsentPolicy.canConfirm(checked) && !saving
}

/**
 * Экран Информированного_согласия (Требование 1).
 *
 * Новое состояние создаётся с каждым экземпляром, поэтому отметка не переносится между показами экрана (1.2).
 * Переключатели берутся из [ConsentState.Initial], где оба выключены (1.11); на возможность сессии они не влияют.
 */
class ConsentViewModel(
    language: Language,
    textVersion: String,
    private val sink: ConsentSink,
) : ViewModel() {
    private val _state = MutableStateFlow(
        ConsentUiState(
            language = language,
            textVersion = textVersion,
            openAi = ConsentState.Initial.openAi.enabled,
            curatorNotify = ConsentState.Initial.curatorNotify.enabled,
        ),
    )
    val state: StateFlow<ConsentUiState> = _state.asStateFlow()

    fun onCheckedChange(checked: Boolean) = _state.update { it.copy(checked = checked) }

    fun onOpenAiChange(enabled: Boolean) = _state.update { it.copy(openAi = enabled) }

    fun onCuratorNotifyChange(enabled: Boolean) = _state.update { it.copy(curatorNotify = enabled) }

    fun onDismissSaveError() = _state.update { it.copy(saveFailed = false) }

    /**
     * Подтверждение. При снятой отметке ничего не фиксируется (1.3).
     * При неудачном сохранении отметка снимается и показывается сообщение (1.6).
     */
    fun onConfirm(onConfirmed: () -> Unit) {
        val current = _state.value
        if (!current.confirmEnabled) return
        _state.update { it.copy(saving = true, saveFailed = false) }
        val decision = ConsentDecision(
            textVersion = current.textVersion,
            language = current.language,
            openAi = current.openAi,
            curatorNotify = current.curatorNotify,
        )
        viewModelScope.launch {
            val saved = try {
                sink.confirm(decision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (saved) {
                _state.update { it.copy(saving = false) }
                onConfirmed()
            } else {
                _state.update { it.copy(saving = false, saveFailed = true, checked = false) }
            }
        }
    }
}
