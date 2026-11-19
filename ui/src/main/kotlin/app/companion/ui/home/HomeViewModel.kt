package app.companion.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.escalation.ContactRole
import app.companion.core.plan.HomePlanSelector
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordId
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние Активной_сессии для главного экрана. */
enum class SessionStatus { IDLE, RUNNING, PAUSED }

/** Последний вечерний диалог с Планом_на_завтра и завершён ли после него следующий (13.5). */
data class HomePlanInput(val lastEvening: EveningRecord?, val nextEveningFinished: Boolean = false)

enum class RecommendationMark { NOT_SUITABLE, DONE }

/** Сохраняет отметку Рекомендации с датой и временем (13.6, 13.7). Реализация — Session_Store. */
fun interface RecommendationMarkSink {
    suspend fun mark(eveningId: RecordId, recommendationId: String, mark: RecommendationMark, at: Timestamp)
}

data class HomeRecommendation(val id: String, val text: String, val done: Boolean)

data class HomePlanUi(
    val eveningId: RecordId,
    val recommendations: List<HomeRecommendation>,
    val callRole: ContactRole,
    val avoid: List<String>,
) {
    /** «Рекомендаций на сегодня нет» (13.9). */
    val noRecommendations: Boolean get() = recommendations.isEmpty()
}

data class HomeUiState(
    val status: SessionStatus = SessionStatus.IDLE,
    /** План_на_завтра вчерашнего вечера; `null`, если сегодня показывать нечего. */
    val plan: HomePlanUi? = null,
    /** Базовый_режим: OpenAI недоступен или выключен. */
    val baseMode: Boolean = false,
    /** Прошлую сессию остановил Android (5.5). */
    val interrupted: Boolean = false,
    val markFailed: Boolean = false,
) {
    /** «Начать» доступна, пока Активная_сессия не идёт (3.1). */
    val startEnabled: Boolean get() = status == SessionStatus.IDLE
}

/**
 * Главный экран. Видимость плана решает [HomePlanSelector] по местному времени [clock] (13.5).
 * «Не подходит» сразу убирает Рекомендацию с экрана (13.6), «выполнено» отмечает её (13.7);
 * если отметку сохранить не удалось, экран возвращается к прежнему виду и показывает сообщение.
 */
class HomeViewModel(
    sessionStatus: Flow<SessionStatus>,
    planInput: Flow<HomePlanInput>,
    baseMode: Flow<Boolean>,
    interrupted: Flow<Boolean>,
    private val marks: RecommendationMarkSink,
    private val clock: Clock,
    private val onInterruptedSeen: () -> Unit = {},
    private val selector: HomePlanSelector = HomePlanSelector(),
) : ViewModel() {

    private data class Local(
        val hidden: Set<String> = emptySet(),
        val done: Set<String> = emptySet(),
        val markFailed: Boolean = false,
        val interruptedDismissed: Boolean = false,
    )

    private val local = MutableStateFlow(Local())
    private val refreshTick = MutableStateFlow(0)

    private val plan: Flow<HomePlanUi?> = combine(planInput, refreshTick, local) { input, _, l -> planUi(input, l) }

    val state: StateFlow<HomeUiState> = combine(sessionStatus, plan, baseMode, interrupted, local) { s, p, b, i, l ->
        HomeUiState(status = s, plan = p, baseMode = b, interrupted = i && !l.interruptedDismissed, markFailed = l.markFailed)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState())

    /** Пересчитать видимость плана, например при возврате на экран после полуночи. */
    fun refresh() = refreshTick.update { it + 1 }

    fun onNotSuitable(recommendationId: String) =
        mark(recommendationId, RecommendationMark.NOT_SUITABLE) { l, add ->
            l.copy(hidden = if (add) l.hidden + recommendationId else l.hidden - recommendationId)
        }

    fun onDone(recommendationId: String) {
        val rec = state.value.plan?.recommendations?.firstOrNull { it.id == recommendationId } ?: return
        if (rec.done) return
        mark(recommendationId, RecommendationMark.DONE) { l, add ->
            l.copy(done = if (add) l.done + recommendationId else l.done - recommendationId)
        }
    }

    fun onDismissMarkError() = local.update { it.copy(markFailed = false) }

    fun onDismissInterrupted() {
        local.update { it.copy(interruptedDismissed = true) }
        onInterruptedSeen()
    }

    private fun mark(id: String, mark: RecommendationMark, apply: (Local, Boolean) -> Local) {
        val plan = state.value.plan ?: return
        if (plan.recommendations.none { it.id == id }) return
        val at = clock.timestamp()
        local.update { apply(it, true).copy(markFailed = false) }
        viewModelScope.launch {
            val saved = try {
                marks.mark(plan.eveningId, id, mark, at)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (!saved) local.update { apply(it, false).copy(markFailed = true) }
        }
    }

    private fun planUi(input: HomePlanInput, l: Local): HomePlanUi? {
        val evening = input.lastEvening ?: return null
        val view = selector.visible(evening, clock.timestamp(), input.nextEveningFinished) ?: return null
        return HomePlanUi(
            eveningId = evening.id,
            recommendations = view.recommendations
                .filter { it.id !in l.hidden }
                .map { HomeRecommendation(it.id, it.text, done = it.doneAt != null || it.id in l.done) },
            callRole = view.callRole,
            avoid = view.avoid,
        )
    }
}
