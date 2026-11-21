package app.companion.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordId
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionStore
import app.companion.core.record.header
import app.companion.core.signing.IntegrityResult
import app.companion.core.signing.SignatureVerifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Что показать об Итоге_дня записи вечернего диалога (21.4, 21.6). */
enum class IntegrityStatus {
    /** «Целостность подтверждена». */
    CONFIRMED,

    /** «Целостность нарушена». */
    BROKEN,

    /** Итог_дня сохранён с отметкой «без подписи». */
    UNSIGNED,
}

data class RecordDetailUiState(
    val loading: Boolean = true,
    /** Запись не найдена: удалена или не существует (15.5). */
    val notFound: Boolean = false,
    /** Запись не удалось прочитать из Session_Store; доступен повтор. */
    val loadFailed: Boolean = false,
    val item: RecordItem? = null,
    val record: SessionRecord? = null,
    /** Только для записи вечернего диалога с Итогом_дня; иначе `null`. */
    val integrity: IntegrityStatus? = null,
    val confirmDelete: Boolean = false,
    val deleting: Boolean = false,
    val deleteFailed: Boolean = false,
    /** Запись удалена; экран возвращается к списку. */
    val deleted: Boolean = false,
)

/**
 * Одна Запись_сессии (15.4, 15.5, 21.6). Для подписанного Итога_дня проверяет подпись [verifier]
 * открытым ключом [publicKey] (`SummarySigner.publicKeyX509()` в `:app`). Если ключ получить не удалось,
 * подтвердить целостность нельзя, и результат — «целостность нарушена», как у [SignatureVerifier]
 * при повреждённом ключе.
 */
class RecordDetailViewModel(
    private val id: RecordId,
    private val store: SessionStore,
    private val publicKey: () -> ByteArray,
    private val verifier: SignatureVerifier = SignatureVerifier(),
) : ViewModel() {

    private val _state = MutableStateFlow(RecordDetailUiState())
    val state: StateFlow<RecordDetailUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun onRetry() {
        if (_state.value.loadFailed) load()
    }

    fun onRequestDelete() {
        _state.update { s -> if (s.record != null && !s.deleted) s.copy(confirmDelete = true) else s }
    }

    /** Отмена: запись остаётся без изменений (15.5). */
    fun onCancelDelete() {
        _state.update { it.copy(confirmDelete = false) }
    }

    fun onConfirmDelete() {
        val s = _state.value
        if (!s.confirmDelete || s.deleting) return
        _state.update { it.copy(confirmDelete = false, deleting = true, deleteFailed = false) }
        viewModelScope.launch {
            val ok = attempt { store.delete(id) }
            _state.update {
                if (ok) it.copy(deleting = false, deleted = true, record = null, item = null, integrity = null)
                else it.copy(deleting = false, deleteFailed = true)
            }
        }
    }

    private fun load() {
        _state.update { it.copy(loading = true, loadFailed = false) }
        viewModelScope.launch {
            var record: SessionRecord? = null
            val ok = attempt { record = store.get(id) }
            val loaded = record
            _state.update {
                when {
                    !ok -> it.copy(loading = false, loadFailed = true)
                    loaded == null -> it.copy(loading = false, notFound = true)
                    else -> it.copy(
                        loading = false,
                        record = loaded,
                        item = loaded.header().toItem(),
                        integrity = integrityOf(loaded),
                    )
                }
            }
        }
    }

    private fun integrityOf(record: SessionRecord): IntegrityStatus? {
        if (record !is EveningRecord) return null
        val summary = record.summary ?: return null
        val signature = summary.signature ?: return IntegrityStatus.UNSIGNED
        val key = try {
            publicKey()
        } catch (e: Exception) {
            return IntegrityStatus.BROKEN
        }
        return when (verifier.verify(summary.summary, signature, key)) {
            IntegrityResult.CONFIRMED -> IntegrityStatus.CONFIRMED
            IntegrityResult.BROKEN -> IntegrityStatus.BROKEN
        }
    }
}
