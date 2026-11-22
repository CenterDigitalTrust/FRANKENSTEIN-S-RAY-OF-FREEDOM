package app.companion.ui.about

import androidx.lifecycle.ViewModel
import app.companion.core.model.ReviewStatus
import app.companion.core.scenario.ScenarioLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AboutUiState(
    /** Сценарии со статусом «черновик» (22.3). */
    val draftCount: Int = 0,
    /** Сценарии со статусом «проверено» (22.3). */
    val reviewedCount: Int = 0,
    /** Только в отладочной сборке: используется встроенная библиотека (9.10). */
    val usedBuiltIn: Boolean = false,
    /** Только в отладочной сборке: ошибки загрузки Сценариев (9.5–9.10). */
    val loadErrors: List<String> = emptyList(),
    /** Показывать ли отладочный раздел. */
    val showDebug: Boolean = false,
) {
    val totalCount: Int get() = draftCount + reviewedCount
}

/**
 * Экран «О приложении» (22.3, 22.4): статус проверки Библиотеки_сценариев по числу Сценариев
 * «черновик» и «проверено». [library] отдаёт загруженную библиотеку (`ScenarioLibraryLoader` в `:app`).
 * [showDebug] = `BuildConfig.DEBUG`: тогда показываются ошибки загрузки и признак встроенной библиотеки.
 * Ошибки содержат только имя файла, id Сценария и путь к полю, без текстов подсказок.
 */
class AboutViewModel(
    library: () -> ScenarioLibrary,
    showDebug: Boolean = false,
) : ViewModel() {

    private val _state = MutableStateFlow(stateOf(library(), showDebug))
    val state: StateFlow<AboutUiState> = _state.asStateFlow()

    private fun stateOf(lib: ScenarioLibrary, debug: Boolean): AboutUiState {
        val reviewed = lib.scenarios.count { it.reviewStatus == ReviewStatus.REVIEWED }
        return AboutUiState(
            draftCount = lib.scenarios.size - reviewed,
            reviewedCount = reviewed,
            usedBuiltIn = debug && lib.usedBuiltIn,
            loadErrors = if (debug) lib.loadErrors.map { it.toString() } else emptyList(),
            showDebug = debug,
        )
    }
}
