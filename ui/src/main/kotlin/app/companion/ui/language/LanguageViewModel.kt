package app.companion.ui.language

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.model.Language
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Сохраняет Выбранный_язык (19.4). Реализация в `:data`/`:app` (задачи 20.4, 27.1). */
fun interface LanguageSelectionSink {
    suspend fun select(language: Language)
}

data class LanguageUiState(
    /** Только языки с полным набором ресурсов, из `LanguageAvailability` (19.5). */
    val available: List<Language>,
    val selected: Language?,
    val saving: Boolean = false,
    /** Последняя попытка сохранить язык не удалась; экран остаётся открытым. */
    val saveFailed: Boolean = false,
) {
    val canContinue: Boolean get() = selected != null && !saving
}

/**
 * Выбор языка при первом запуске, до экрана согласия (19.2).
 * [available] — результат `LanguageAvailability.availableLanguages()`; [initial] — текущий или системный язык,
 * если он есть среди доступных.
 */
class LanguageViewModel(
    available: List<Language>,
    initial: Language?,
    private val sink: LanguageSelectionSink,
) : ViewModel() {
    private val _state = MutableStateFlow(
        LanguageUiState(available = available, selected = initial?.takeIf { it in available }),
    )
    val state: StateFlow<LanguageUiState> = _state.asStateFlow()

    fun onSelect(language: Language) {
        if (language !in _state.value.available) return
        _state.update { it.copy(selected = language) }
    }

    /** Сохраняет выбор и вызывает [onDone] с выбранным языком. */
    fun onContinue(onDone: (Language) -> Unit) {
        val current = _state.value
        val language = current.selected ?: return
        if (current.saving) return
        _state.update { it.copy(saving = true, saveFailed = false) }
        viewModelScope.launch {
            val saved = try {
                sink.select(language)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            _state.update { it.copy(saving = false, saveFailed = !saved) }
            if (saved) onDone(language)
        }
    }
}
