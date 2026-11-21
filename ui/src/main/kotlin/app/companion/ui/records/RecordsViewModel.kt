package app.companion.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.record.CloseReason
import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionStore
import app.companion.core.time.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Экспорт выбранных Записей_сессий (15.7). Реализует `:app` поверх `RecordExporter` (`:data`, задача 20.5):
 * файл с записями, хешами, подписями и открытым ключом и системное меню «Поделиться».
 * Файл никуда не передаётся, пока Пользователь сам не выберет получателя.
 * Возвращает `false`, если файл создать не удалось.
 */
fun interface RecordsExport {
    suspend fun export(records: List<SessionRecord>): Boolean
}

/** Строка списка записей: дата и время начала, длительность (15.4). */
data class RecordItem(
    val id: RecordId,
    val kind: RecordKind,
    val startedAt: Timestamp,
    /** Длительность в секундах; `null`, если время окончания не записано. */
    val durationSeconds: Long?,
    /** Отметка «прервано системой» (5.5). */
    val interrupted: Boolean,
)

fun RecordHeader.toItem(): RecordItem = RecordItem(
    id = id,
    kind = kind,
    startedAt = startedAt,
    durationSeconds = endedAt?.let { (it.epochSeconds - startedAt.epochSeconds).coerceAtLeast(0) },
    interrupted = closeReason == CloseReason.SYSTEM_KILLED || closeReason == CloseReason.CRASH_RECOVERED,
)

enum class RecordsNotice {
    /** Список не удалось прочитать из Session_Store. */
    LOAD_FAILED,

    /** Удаление не выполнено; запись осталась без изменений. */
    DELETE_FAILED,

    /** Файл экспорта не создан. */
    EXPORT_FAILED,
}

data class RecordsUiState(
    val loading: Boolean = true,
    /** От новых к старым по времени начала (15.4). */
    val items: List<RecordItem> = emptyList(),
    /** Записи, выбранные для экспорта (15.7). */
    val selected: Set<RecordId> = emptySet(),
    /** Запись, для которой открыт диалог подтверждения удаления (15.5). */
    val confirmDelete: RecordId? = null,
    val exporting: Boolean = false,
    val notices: List<RecordsNotice> = emptyList(),
) {
    /** Сообщение «записей нет» (15.4). */
    val empty: Boolean get() = !loading && items.isEmpty() && RecordsNotice.LOAD_FAILED !in notices

    /** Экспорт недоступен, пока не выбрана ни одна запись (15.7). */
    val canExport: Boolean get() = selected.isNotEmpty() && !exporting
}

/**
 * Список Записей_сессий в Data_Manager (15.4, 15.5, 15.7). Читает и удаляет записи через [store],
 * экспортирует выбранные через [export]. Загрузку запускает экран ([refresh]) при каждом показе,
 * поэтому после удаления на экране записи список обновляется.
 */
class RecordsViewModel(
    private val store: SessionStore,
    private val export: RecordsExport,
) : ViewModel() {

    private val _state = MutableStateFlow(RecordsUiState())
    val state: StateFlow<RecordsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch { load() }
    }

    /** Отметить запись для экспорта или снять отметку. */
    fun onToggleSelected(id: RecordId) {
        _state.update { s ->
            when {
                id in s.selected -> s.copy(selected = s.selected - id)
                s.items.any { it.id == id } -> s.copy(selected = s.selected + id)
                else -> s
            }
        }
    }

    fun onRequestDelete(id: RecordId) {
        _state.update { s -> if (s.items.any { it.id == id }) s.copy(confirmDelete = id) else s }
    }

    /** Отмена в диалоге подтверждения: запись остаётся без изменений (15.5). */
    fun onCancelDelete() {
        _state.update { it.copy(confirmDelete = null) }
    }

    fun onConfirmDelete() {
        val id = _state.value.confirmDelete ?: return
        _state.update { it.copy(confirmDelete = null, notices = it.notices - RecordsNotice.DELETE_FAILED) }
        viewModelScope.launch {
            val ok = attempt { store.delete(id) }
            if (ok) {
                _state.update { s -> s.copy(items = s.items.filterNot { it.id == id }, selected = s.selected - id) }
            } else {
                addNotice(RecordsNotice.DELETE_FAILED)
            }
            refresh()
        }
    }

    /** Экспорт только выбранных записей в порядке списка; удалённые к этому моменту записи пропускаются. */
    fun onExport() {
        val s = _state.value
        if (!s.canExport) return
        val ids = s.items.map { it.id }.filter { it in s.selected }
        _state.update { it.copy(exporting = true, notices = it.notices - RecordsNotice.EXPORT_FAILED) }
        viewModelScope.launch {
            var ok = false
            attempt {
                val records = ids.mapNotNull { store.get(it) }
                ok = records.isNotEmpty() && export.export(records)
            }
            _state.update { it.copy(exporting = false) }
            if (!ok) addNotice(RecordsNotice.EXPORT_FAILED)
        }
    }

    fun onDismissNotice(notice: RecordsNotice) {
        _state.update { it.copy(notices = it.notices - notice) }
    }

    private suspend fun load() {
        _state.update { it.copy(loading = true) }
        var headers: List<RecordHeader>? = null
        attempt { headers = store.list() }
        val loaded = headers
        if (loaded == null) {
            _state.update { it.copy(loading = false) }
            addNotice(RecordsNotice.LOAD_FAILED)
            return
        }
        val items = loaded
            .sortedWith(compareByDescending<RecordHeader> { it.startedAt.epochSeconds }.thenBy { it.id.value })
            .map { it.toItem() }
        val ids = items.map { it.id }.toSet()
        _state.update { s ->
            s.copy(
                loading = false,
                items = items,
                selected = s.selected intersect ids,
                confirmDelete = s.confirmDelete?.takeIf { it in ids },
                notices = s.notices - RecordsNotice.LOAD_FAILED,
            )
        }
    }

    private fun addNotice(notice: RecordsNotice) =
        _state.update { if (notice in it.notices) it else it.copy(notices = it.notices + notice) }
}

/** Выполняет [block]; любая ошибка, кроме отмены корутины, даёт `false`. */
internal suspend fun attempt(block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}
