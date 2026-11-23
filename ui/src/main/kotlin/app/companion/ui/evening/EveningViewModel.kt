package app.companion.ui.evening

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.evening.DialogueEffect
import app.companion.core.evening.DialogueInput
import app.companion.core.evening.EveningDialogueMachine
import app.companion.core.evening.EveningInput
import app.companion.core.evening.QuestionKind
import app.companion.core.model.Language
import app.companion.core.plan.TomorrowPlan
import app.companion.core.record.DaySummary
import app.companion.core.record.DaySummaryRecord
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordEvent
import app.companion.core.record.Speaker
import app.companion.core.record.TurnType
import app.companion.core.signing.SummarySigner
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.VoiceOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Режим вечернего диалога, выбранный Пользователем (12.14). */
enum class EveningMode { VOICE, TEXT }

/** Итог одного прослушивания в вечернем режиме Speech_Engine. */
sealed interface VoiceReply {
    data class Recognized(val text: String) : VoiceReply

    /** Реплика не распознана или Speech_Engine недоступен (12.15). */
    data object NotRecognized : VoiceReply
}

/**
 * Голосовой ввод вечернего диалога. Реализует `:app` поверх Speech_Engine в вечернем режиме:
 * микрофон включается только внутри [listen] и выключается при возврате или отмене корутины.
 */
fun interface EveningVoiceInput {
    suspend fun listen(language: Language): VoiceReply
}

/** Сохранение результатов диалога. Реализует `:app` поверх Session_Store (`:ui` не зависит от `:data`). */
interface EveningStore {
    /** План_на_завтра (13.4); до 3 повторов выполняет хранилище (13.10). `false` — все попытки неудачны. */
    suspend fun savePlan(plan: TomorrowPlan, noRecommendations: Boolean): Boolean

    /** Закрытая Запись_сессии вечернего диалога (12.13), атомарно. `false` — сохранить не удалось (12.16). */
    suspend fun saveRecord(record: EveningRecord): Boolean
}

/** Сообщения экрана; остаются, пока их не закроют или не исчезнет причина. */
enum class EveningNotice {
    /** Summary_Signer не смог подписать: Итог_дня сохраняется «без подписи» (21.5). */
    SIGNING_FAILED,

    /** План_на_завтра не сохранён после повторов (13.10); ответы остаются в Записи_сессии. */
    PLAN_SAVE_FAILED,

    /** Запись_сессии не сохранена; содержимое в памяти, доступен «Повторить» (12.16). */
    RECORD_SAVE_FAILED,
}

enum class InputError { EMPTY, TOO_LONG }

/** Реплика в чате; [skipped] — вопрос пропущен Пользователем. */
data class ChatLine(val speaker: Speaker, val type: TurnType, val text: String?, val skipped: Boolean)

data class EveningUiState(
    /** Идёт подготовка Повестки_вечера. */
    val starting: Boolean = true,
    /** Данные для диалога не загрузились; доступен повтор. */
    val startFailed: Boolean = false,
    val textMode: Boolean = false,
    /** Номер текущего этапа 1–6. */
    val stage: Int? = null,
    val chat: List<ChatLine> = emptyList(),
    /** Отметка «базовый режим» (12.17). */
    val baseModeLabel: String? = null,
    /** Пять кнопок оценки (12.3). */
    val ratingButtons: Boolean = false,
    /** Предел длины текстового ответа: 500 для вопросов этапа 4 (12.8), иначе 2000 (12.6). */
    val inputLimit: Int = EveningViewModel.MAX_TEXT,
    val inputError: InputError? = null,
    /** Микрофон включён (только голосовой режим). */
    val listening: Boolean = false,
    /** Можно повторить реплику голосом (голосовой режим, ждём ответа, микрофон выключен). */
    val canListen: Boolean = false,
    val plan: TomorrowPlan? = null,
    val noRecommendations: Boolean = false,
    /** Итог_дня этапа 6 (21.1). */
    val summary: DaySummary? = null,
    val awaitingSignature: Boolean = false,
    /** Диалог завершён; дальше только сохранение. */
    val dialogueEnded: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
    /** Пользователь отказался от сохранения после неудачи (12.16). */
    val discarded: Boolean = false,
    val notices: List<EveningNotice> = emptyList(),
) {
    /** «Пропустить вопрос» и «Завершить диалог» видны всё время диалога (12.12). */
    val controlsVisible: Boolean get() = !starting && !startFailed && !dialogueEnded
}

/**
 * Вечерний диалог (12, 13, 21). Ведёт [machine] и исполняет его эффекты: реплики агента произносятся через
 * [voiceOutput] (только голосовой режим), План_на_завтра и Запись_сессии сохраняются через [store], Итог_дня
 * подписывается [signer] при выборе «Сохранить с подписью», [onEscalate] передаёт сигнал опасности в `:app`
 * (экран помощи и Escalation_Manager), [onEvent] получает события журнала открытой записи (14.10).
 *
 * [prepare] собирает [EveningInput] (Повестка_вечера, паттерны, Сводка_истории). Вызовы автомата идут
 * последовательно из одной корутины. В текстовом режиме [voiceInput] не вызывается и микрофон не включается (12.14).
 */
class EveningViewModel(
    private val machine: EveningDialogueMachine,
    private val prepare: suspend () -> EveningInput,
    private val language: Language,
    private val mode: EveningMode,
    private val voiceOutput: VoiceOutput?,
    private val voiceInput: EveningVoiceInput?,
    private val signer: SummarySigner,
    private val store: EveningStore,
    private val onEscalate: (DialogueEffect.Escalate) -> Unit,
    private val onEvent: (RecordEvent) -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow(EveningUiState(textMode = mode == EveningMode.TEXT))
    val state: StateFlow<EveningUiState> = _state.asStateFlow()

    private val inputs = Channel<DialogueInput>(Channel.UNLIMITED)
    private var listenJob: Job? = null
    private var pending: EveningRecord? = null
    private var awaitingReply = false

    /** После нераспознанной голосовой реплики микрофон включается только по кнопке (12.15). */
    private var autoListen = true

    private val voiceEnabled: Boolean get() = mode == EveningMode.VOICE && voiceInput != null

    init {
        begin()
    }

    fun onRetryStart() {
        if (_state.value.startFailed) begin()
    }

    /** Кнопка оценки 1–5 (12.3). */
    fun onRating(value: Int) {
        if (value !in 1..5 || !_state.value.ratingButtons) return
        submit(DialogueInput.Rating(value.toString()))
    }

    /** Текстовый ответ. `false` — текст не прошёл проверку длины, [EveningUiState.inputError] указывает причину. */
    fun onSendText(text: String): Boolean {
        val s = _state.value
        if (!s.controlsVisible) return false
        val error = when {
            text.isBlank() -> InputError.EMPTY
            text.trim().length > s.inputLimit -> InputError.TOO_LONG
            else -> null
        }
        if (error != null) {
            _state.update { it.copy(inputError = error) }
            return false
        }
        submit(DialogueInput.UserText(text.trim()))
        return true
    }

    fun onSkip() {
        if (_state.value.controlsVisible) submit(DialogueInput.Skip)
    }

    fun onFinish() {
        if (_state.value.controlsVisible) submit(DialogueInput.Finish)
    }

    /** Этап 6: «Сохранить с подписью» (`true`) или «Без подписи» (`false`) (21.1). */
    fun onSignChoice(signed: Boolean) {
        if (_state.value.awaitingSignature) submit(DialogueInput.SignChoice(signed))
    }

    /** «Сказать ещё раз»: включить микрофон для текущего вопроса (голосовой режим). */
    fun onListen() {
        if (_state.value.canListen) startListening()
    }

    fun onRetrySave() {
        if (pending == null || _state.value.saving) return
        viewModelScope.launch { save() }
    }

    /** Отказ от сохранения после неудачи: содержимое диалога больше не хранится (12.16). */
    fun onDiscard() {
        if (pending == null || _state.value.saving) return
        pending = null
        _state.update { it.copy(discarded = true, notices = it.notices - EveningNotice.RECORD_SAVE_FAILED) }
    }

    fun onDismissNotice(notice: EveningNotice) {
        if (notice == EveningNotice.RECORD_SAVE_FAILED && pending != null) return
        _state.update { it.copy(notices = it.notices - notice) }
    }

    override fun onCleared() {
        listenJob?.cancel()
        if (mode == EveningMode.VOICE) voiceOutput?.stop()
    }

    // ---- ход диалога ----

    private fun begin() {
        _state.update { it.copy(starting = true, startFailed = false) }
        viewModelScope.launch {
            val input = try {
                prepare()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (input == null) {
                _state.update { it.copy(starting = false, startFailed = true) }
                return@launch
            }
            _state.update { it.copy(starting = false) }
            execute(machine.start(input))
            afterStep()
            for (event in inputs) {
                beforeStep()
                execute(machine.handle(event))
                afterStep()
            }
        }
    }

    private fun submit(event: DialogueInput) {
        stopListening()
        autoListen = true
        inputs.trySend(event)
    }

    private fun beforeStep() {
        _state.update { it.copy(ratingButtons = false, inputError = null, canListen = false) }
    }

    private fun afterStep() {
        val m = machine.state
        awaitingReply = !m.finished && !m.interrupted && m.awaiting != null
        _state.update {
            it.copy(
                stage = m.stage?.number ?: it.stage,
                inputLimit = if (m.awaiting == QuestionKind.USER_QUESTIONS) MAX_QUESTION else MAX_TEXT,
                awaitingSignature = m.awaitingSignature && !m.finished,
                canListen = voiceEnabled && awaitingReply && listenJob?.isActive != true,
            )
        }
        if (voiceEnabled && awaitingReply && autoListen) startListening()
    }

    private suspend fun execute(effects: List<DialogueEffect>) {
        for (effect in effects) {
            when (effect) {
                is DialogueEffect.StageStarted -> _state.update { it.copy(stage = effect.stage.number) }
                is DialogueEffect.ShowAgentTurn -> {
                    val turn = effect.turn
                    _state.update { it.copy(chat = it.chat + ChatLine(Speaker.AGENT, turn.type, turn.text, skipped = false)) }
                    turn.text?.let { speak(it) }
                }
                DialogueEffect.ShowRatingButtons -> _state.update { it.copy(ratingButtons = true) }
                is DialogueEffect.ShowBaseModeLabel -> _state.update { it.copy(baseModeLabel = effect.label) }
                is DialogueEffect.Escalate -> onEscalate(effect)
                is DialogueEffect.SavePlan -> savePlan(effect)
                is DialogueEffect.AskSignature -> _state.update { it.copy(summary = effect.summary, awaitingSignature = true) }
                is DialogueEffect.SaveRecord -> complete(effect)
                is DialogueEffect.RecordEventEffect -> {
                    onEvent(effect.event)
                    val event = effect.event
                    if (event is RecordEvent.Turn && event.turn.speaker == Speaker.USER) {
                        val t = event.turn
                        _state.update { it.copy(chat = it.chat + ChatLine(Speaker.USER, t.type, t.text, t.skipped)) }
                    }
                }
            }
        }
    }

    private suspend fun speak(text: String) {
        if (mode != EveningMode.VOICE) return
        val out = voiceOutput ?: return
        try {
            // Вечерний диалог может звучать через динамик (Д9); дневные Подсказки сюда не попадают.
            out.speak(text, language, OutputRoute.ANY)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Текст уже показан в чате; отказ голоса не останавливает диалог (16.11).
        }
    }

    private suspend fun savePlan(effect: DialogueEffect.SavePlan) {
        _state.update { it.copy(plan = effect.plan, noRecommendations = effect.noRecommendations) }
        val ok = attempt { store.savePlan(effect.plan, effect.noRecommendations) }
        if (!ok) addNotice(EveningNotice.PLAN_SAVE_FAILED)
    }

    /** Подпись Итога_дня по выбору Пользователя (21.2) и сохранение Записи_сессии (12.13). */
    private suspend fun complete(effect: DialogueEffect.SaveRecord) {
        stopListening()
        awaitingReply = false
        _state.update { it.copy(dialogueEnded = true, awaitingSignature = false, ratingButtons = false, canListen = false) }
        var record = effect.record
        val summary = record.summary
        if (effect.signSummary && summary != null) {
            val signed = try {
                signer.sign(summary.summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val signature = signed.getOrNull()
            if (signature != null) {
                record = record.copy(summary = DaySummaryRecord(summary.summary, signature, unsigned = false))
            } else {
                addNotice(EveningNotice.SIGNING_FAILED) // 21.5: Итог_дня остаётся «без подписи»
            }
        }
        pending = record
        save()
    }

    private suspend fun save() {
        val record = pending ?: return
        _state.update { it.copy(saving = true, notices = it.notices - EveningNotice.RECORD_SAVE_FAILED) }
        val ok = attempt { store.saveRecord(record) }
        if (ok) {
            pending = null
            _state.update { it.copy(saving = false, saved = true) }
        } else {
            _state.update { it.copy(saving = false) }
            addNotice(EveningNotice.RECORD_SAVE_FAILED)
        }
    }

    private fun addNotice(notice: EveningNotice) =
        _state.update { if (notice in it.notices) it else it.copy(notices = it.notices + notice) }

    private suspend fun attempt(block: suspend () -> Boolean): Boolean = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    // ---- голосовой ввод ----

    private fun startListening() {
        val voice = voiceInput ?: return
        if (mode != EveningMode.VOICE || listenJob?.isActive == true) return
        _state.update { it.copy(listening = true, canListen = false) }
        listenJob = viewModelScope.launch {
            val reply = try {
                voice.listen(language)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                VoiceReply.NotRecognized
            }
            _state.update { it.copy(listening = false) }
            val event = toInput(reply)
            autoListen = event != DialogueInput.NotRecognized
            inputs.trySend(event)
        }
    }

    private fun stopListening() {
        listenJob?.cancel()
        listenJob = null
        _state.update { it.copy(listening = false) }
    }

    private fun toInput(reply: VoiceReply): DialogueInput = when (reply) {
        VoiceReply.NotRecognized -> DialogueInput.NotRecognized
        is VoiceReply.Recognized -> {
            val text = reply.text.trim()
            when {
                text.isEmpty() -> DialogueInput.NotRecognized
                machine.state.awaiting == QuestionKind.RATING -> DialogueInput.Rating(text)
                else -> DialogueInput.UserText(text.take(if (machine.state.awaiting == QuestionKind.USER_QUESTIONS) MAX_QUESTION else MAX_TEXT))
            }
        }
    }

    companion object {
        const val MAX_TEXT = EveningDialogueMachine.MAX_SITUATION_CHARS
        const val MAX_QUESTION = EveningDialogueMachine.MAX_QUESTION_CHARS
    }
}
