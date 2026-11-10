package app.companion.core.evening

import app.companion.core.escalation.ContactRole
import app.companion.core.filter.FilterInput
import app.companion.core.filter.FilterResult
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.filter.TextType
import app.companion.core.filter.recordCategory
import app.companion.core.history.Pattern
import app.companion.core.lang.LegalKind
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.llm.LlmResult
import app.companion.core.llm.LlmTimeouts
import app.companion.core.llm.TurnKind
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.plan.BasePlanBuilder
import app.companion.core.plan.PlanExclusions
import app.companion.core.plan.PlanOutcome
import app.companion.core.plan.Recommendation
import app.companion.core.plan.RecommendationChecker
import app.companion.core.plan.TomorrowPlan
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.DaySummary
import app.companion.core.record.DaySummaryRecord
import app.companion.core.record.DialogueTurn
import app.companion.core.record.EveningRecord
import app.companion.core.record.OpenRecordHeader
import app.companion.core.record.RecordAssembler
import app.companion.core.record.RecordEvent
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.ReplacementEvent
import app.companion.core.record.SessionRecord
import app.companion.core.record.SituationEntry
import app.companion.core.record.Speaker
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TriggerEntry
import app.companion.core.record.TriggerOutcome
import app.companion.core.record.TurnType
import app.companion.core.risk.Match
import app.companion.core.scenario.ScenarioLibrary
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import app.companion.core.time.timeOfDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Ввод Пользователя в вечернем диалоге. */
sealed interface DialogueInput {
    /** Оценка дня голосом или кнопкой (12.3). */
    data class Rating(val raw: String) : DialogueInput

    /** Ответ голосом (после распознавания) или текстом. */
    data class UserText(val text: String) : DialogueInput

    /** «Пропустить вопрос» (12.12). */
    data object Skip : DialogueInput

    /** «Завершить диалог» (12.12). */
    data object Finish : DialogueInput

    /** Speech_Engine не распознал реплику или недоступен (12.15). */
    data object NotRecognized : DialogueInput

    /** Выбор на этапе 6: `true` — «Сохранить с подписью», `false` — «Без подписи», `null` — закрыт без выбора (21.4). */
    data class SignChoice(val signed: Boolean?) : DialogueInput
}

/** Эффекты автомата; их исполняет ViewModel (показ, голос, хранилище, эскалация, подпись). */
sealed interface DialogueEffect {
    data class StageStarted(val stage: Stage) : DialogueEffect

    /** Реплика агента, уже прошедшая Response_Filter. [awaitsReply] — это вопрос, ждущий ответа. */
    data class ShowAgentTurn(val turn: DialogueTurn, val stage: Stage, val awaitsReply: Boolean) : DialogueEffect

    data object ShowRatingButtons : DialogueEffect

    /** Отметка «базовый режим» (12.17), показывается один раз. */
    data class ShowBaseModeLabel(val label: String) : DialogueEffect

    /** Сигнал опасности (12.18, 18.7): красный Уровень по S11 через Escalation_Manager. */
    data class Escalate(val scenario: ScenarioId, val level: Level = Level.RED) : DialogueEffect

    /** План_на_завтра для сохранения (13.4); [noRecommendations] — состояние 13.9. */
    data class SavePlan(val plan: TomorrowPlan, val noRecommendations: Boolean) : DialogueEffect

    /** Этап 6: показать Итог_дня и кнопки «Сохранить с подписью» / «Без подписи» (21.1). */
    data class AskSignature(val summary: DaySummary) : DialogueEffect

    /**
     * Закрытая Запись_сессии вечернего диалога (12.13). Итог_дня в ней сохранён «без подписи»; при
     * [signSummary] ViewModel подписывает его через Summary_Signer и заменяет перед сохранением (21.2, 21.5).
     */
    data class SaveRecord(val record: EveningRecord, val signSummary: Boolean) : DialogueEffect

    /** Событие для журнала открытой записи (14.10). */
    data class RecordEventEffect(val event: RecordEvent) : DialogueEffect
}

/** Входные данные вечернего диалога (см. диаграмму «Вечерний диалог»). */
data class EveningInput(
    val recordId: RecordId,
    val todayRecords: List<SessionRecord>,
    val agenda: List<AgendaItem>,
    val patterns: List<Pattern>,
    val historySummary: String?,
    /** Рекомендации вчерашнего Плана_на_завтра, отмеченные «выполнено» (13.7). */
    val yesterdayDone: List<Recommendation>,
    val excluded: PlanExclusions,
    val llmAvailable: Boolean,
    /** Роль «кому позвонить» из настроек (13.1). */
    val callRole: ContactRole = ContactRole.CURATOR,
)

/** Вопрос агента, ждущий ответа. */
enum class QuestionKind {
    RATING, WENT_WELL, WHAT_MATTERS, INCIDENT_SITUATION, INCIDENT_FEELING, INCIDENT_ACTION, INCIDENT_DIFFERENTLY,
    DESCRIBE_SITUATION, FOLLOW_UP, USER_QUESTIONS,
}

/** Снимок состояния автомата. */
data class EveningState(
    val stage: Stage?,
    val awaiting: QuestionKind?,
    val awaitingSignature: Boolean,
    val baseMode: Boolean,
    val interrupted: Boolean,
    val finished: Boolean,
    val positives: Int,
    val remarks: Int,
)

/**
 * Автомат вечернего диалога (12, 13, 21). Этапы строго 1→6; каждый ввод проверяется в порядке: сигнал опасности →
 * правовой вопрос → «почему ты так сказал?» → обработка этапа (LLM с тайм-аутом 10 с или Базовый_режим).
 * Каждая реплика агента проходит Response_Filter; реплики LLM о Сценарии требуют маркер предположения (11.1, 11.2);
 * Замечания допускаются только через [FeedbackBalance] (11.5).
 *
 * Автомат не обращается к хранилищу, экрану и голосу: результат каждого шага — список [DialogueEffect].
 * Вызовы [start] и [handle] должны идти последовательно из одной корутины.
 */
class EveningDialogueMachine(
    private val library: ScenarioLibrary,
    private val ctx: DialogueContext,
    private val llm: LlmClient,
    private val filter: ResponseFilter,
    private val format: FormatChecker,
    private val legal: LegalRouter,
    private val danger: DangerSignalDetector,
    private val why: WhyExplainer,
    private val advisor: SituationAdvisor,
    private val planBuilder: BasePlanBuilder,
    private val requests: LlmRequestBuilder,
    private val clock: Clock,
    private val llmTimeoutMs: Long = LlmTimeouts.EVENING_MS,
) {
    private class Question(
        val kind: QuestionKind,
        val text: String,
        val item: AgendaItem? = null,
        /** Реплика перед вопросом (например, вступление к срабатыванию). */
        val preface: String? = null,
    )

    private val checker = RecommendationChecker(format, filter)
    private val balance = FeedbackBalance()
    private val events = mutableListOf<RecordEvent>()
    private val queue = ArrayDeque<Question>()
    private var out = mutableListOf<DialogueEffect>()

    private lateinit var input: EveningInput
    private lateinit var startedAt: Timestamp
    private var stage: Stage? = null
    private var current: Question? = null
    private var awaitingSignature = false
    private var baseMode = false
    private var baseLabelShown = false
    private var interrupted = false
    private var finished = false
    private var ratingRepeated = false
    private var userQuestions = 0
    private var supportIndex = 0
    private var rating: DayRating = DayRating.NotSet
    private var reviewed: List<AgendaItem> = emptyList()
    private val wentWell = mutableListOf<String>()
    private val userAnswers = mutableListOf<String>()
    private var plan: TomorrowPlan? = null
    private var summary: DaySummary? = null

    val state: EveningState
        get() = EveningState(
            stage = stage,
            awaiting = current?.kind,
            awaitingSignature = awaitingSignature,
            baseMode = baseMode,
            interrupted = interrupted,
            finished = finished,
            positives = balance.positives,
            remarks = balance.remarks,
        )

    suspend fun start(input: EveningInput): List<DialogueEffect> = step {
        check(stage == null) { "dialogue already started" }
        this.input = input
        startedAt = clock.timestamp()
        baseMode = !input.llmAvailable
        if (baseMode) showBaseModeLabel()
        stage = Stage.RATING
        say(text("greeting"), TurnType.ANSWER)
        enterStage(Stage.RATING)
    }

    suspend fun handle(event: DialogueInput): List<DialogueEffect> = step {
        if (stage == null || finished) return@step
        when (event) {
            DialogueInput.Finish -> if (awaitingSignature) complete(signed = false) else finish(CloseReason.DIALOGUE_FINISHED_EARLY)
            DialogueInput.NotRecognized -> if (interrupted) support() else notRecognized()
            DialogueInput.Skip -> when {
                interrupted -> support()
                awaitingSignature -> complete(signed = false)
                else -> skip()
            }
            is DialogueInput.SignChoice -> if (awaitingSignature && !interrupted) complete(event.signed == true)
            is DialogueInput.Rating -> onText(event.raw)
            is DialogueInput.UserText -> onText(event.text)
        }
    }

    // ---- ход диалога ----

    private suspend fun enterStage(s: Stage) {
        stage = s
        out += DialogueEffect.StageStarted(s)
        when (s) {
            Stage.RATING -> {
                queue += Question(QuestionKind.RATING, text("rateDay"))
                askNext()
            }
            Stage.WENT_WELL -> {
                wentWellStatements()
                queue += Question(QuestionKind.WENT_WELL, text("whatWentWell"))
                queue += Question(QuestionKind.WHAT_MATTERS, text("whatMatters"))
                askNext()
            }
            Stage.DIFFICULT -> {
                difficultStatements()
                askNext()
            }
            Stage.QUESTIONS -> {
                queue += Question(QuestionKind.USER_QUESTIONS, text("questionsInvite"))
                askNext()
            }
            Stage.PLAN -> {
                buildPlan()
                enterStage(Stage.SUMMARY)
            }
            Stage.SUMMARY -> {
                val s6 = DaySummary(rating, wentWell.toList(), reviewed.map { "«${it.scenarioName}» ${it.at.timeOfDay()}" }, plan?.toRecord())
                summary = s6
                say(text("summaryIntro"), TurnType.ANSWER)
                awaitingSignature = true
                out += DialogueEffect.AskSignature(s6)
            }
        }
    }

    private suspend fun askNext() {
        val next = queue.removeFirstOrNull()
        if (next == null) {
            current = null
            val following = Stage.entries.firstOrNull { it.number == stage!!.number + 1 } ?: return
            enterStage(following)
            return
        }
        current = next
        next.preface?.let { say(it, TurnType.ANSWER) }
        say(next.text, TurnType.QUESTION, TextType.QUESTION, awaits = true)
        if (next.kind == QuestionKind.RATING) out += DialogueEffect.ShowRatingButtons
    }

    /** Этап 2: сначала успехи дня, затем вопросы (12.4). */
    private fun wentWellStatements() {
        val successes = input.agenda.filter { it.success }.sortedBy { it.at.epochSeconds }
            .map { "«${it.scenarioName}» (${it.at.timeOfDay()})" } +
            input.yesterdayDone.map { SituationAdvisor.inline(it.text) }
        if (successes.isNotEmpty()) {
            val shown = say(text("successesIntro").replace("{successes}", successes.joinToString("; ")), TurnType.POSITIVE)
            if (shown) repeat(successes.size) { positive() }
            wentWell += successes
        }
        if (input.agenda.none { it.level > Level.GREEN }) {
            if (say(text("noIncidentsPositive"), TurnType.POSITIVE)) positive()
        }
    }

    /** Этап 3: паттерны (20.4), не более 5 срабатываний по порядку с названием и ЧЧ:ММ (12.5), описание ситуации (12.6). */
    private fun difficultStatements() {
        for (p in input.patterns) {
            val name = library.byId(p.scenarioId)?.name?.get(ctx.language)
                ?: input.agenda.firstOrNull { it.scenarioId == p.scenarioId }?.scenarioName
                ?: continue
            say(text("patternNote").replace("{scenario}", name), TurnType.ANSWER)
        }
        reviewed = input.agenda.filter { it.level > Level.GREEN }.sortedBy { it.at.epochSeconds }.take(MAX_INCIDENTS)
        for (item in reviewed) {
            val time = item.at.timeOfDay()
            val label = "«${item.scenarioName}», $time."
            val intro = text("incidentIntro").replace("{time}", time).replace("{scenario}", item.scenarioName)
            val situation = scenarioQuestion(item) ?: text("incidentSituation")
            queue += Question(QuestionKind.INCIDENT_SITUATION, "$label $situation", item, preface = intro)
            queue += Question(QuestionKind.INCIDENT_FEELING, "$label ${text("incidentFeeling")}", item)
            queue += Question(QuestionKind.INCIDENT_ACTION, "$label ${text("incidentAction")}", item)
            queue += Question(QuestionKind.INCIDENT_DIFFERENTLY, "$label ${text("incidentDifferently")}", item)
        }
        queue += Question(QuestionKind.DESCRIBE_SITUATION, text("describeSituation"))
    }

    /** В Базовом_режиме вопрос о ситуации берётся из `eveningQuestions` Сценария (12.17); они написаны на «ты». */
    private fun scenarioQuestion(item: AgendaItem): String? {
        if (!baseMode || ctx.addressForm != AddressForm.INFORMAL) return null
        return library.byId(item.scenarioId)?.eveningQuestions?.get(ctx.language)?.firstOrNull()
    }

    private suspend fun onText(raw: String) {
        val text = raw.trim()
        if (interrupted) {
            if (text.isNotEmpty()) userTurn(text)
            support()
            return
        }
        if (text.isEmpty()) {
            notRecognized()
            return
        }
        userTurn(text)
        val q = current
        // 1. Сигнал опасности (12.18).
        if (danger.isDanger(text, ctx.language)) {
            interrupt()
            return
        }
        // 2. Правовой вопрос — без LLM (11.6, 11.7).
        legal.classify(text, ctx.language)?.let { kind ->
            say(legal.reply(kind, ctx), TurnType.LAWYER_REDIRECT)
            if (q?.kind == QuestionKind.USER_QUESTIONS) afterUserQuestion()
            return
        }
        // 3. «Почему ты так сказал?» — на устройстве (12.9).
        if (why.isWhyQuestion(text, ctx)) {
            explainWhy(q)
            if (q?.kind == QuestionKind.USER_QUESTIONS) afterUserQuestion()
            return
        }
        // 4. Обработка этапа. Без текущего вопроса (этап 6) ждём выбор подписи.
        if (q == null) return
        when (q.kind) {
            QuestionKind.RATING -> onRating(text)
            QuestionKind.DESCRIBE_SITUATION -> {
                if (onSituation(text)) askNext()
            }
            QuestionKind.USER_QUESTIONS -> {
                if (onUserQuestion(text)) afterUserQuestion()
            }
            QuestionKind.FOLLOW_UP -> {
                userAnswers += text
                askNext()
            }
            else -> {
                userAnswers += text
                if (q.kind == QuestionKind.WENT_WELL) wentWell += text
                if (react(q, text)) askNext()
            }
        }
    }

    private suspend fun onRating(text: String) {
        val value = RatingParser.parse(text, ctx.language)
        if (value != null) {
            rating = DayRating.Value(value)
            record(RecordEvent.Rating(clock.timestamp(), rating))
            askNext()
            return
        }
        if (!ratingRepeated) {
            ratingRepeated = true
            say(text("rateDayRepeat"), TurnType.QUESTION, TextType.QUESTION, awaits = true)
            out += DialogueEffect.ShowRatingButtons
        } else {
            askNext() // просьба уже повторена один раз: оценка остаётся «не указана»
        }
    }

    /**
     * Ответ LLM на реплику этапов 2–3. `true` — перейти к следующему вопросу, `false` — ждать ответа
     * на уточняющий вопрос или диалог прерван.
     */
    private suspend fun react(q: Question, userText: String): Boolean {
        val agenda = q.item?.let { listOf(it) } ?: if (stage == Stage.WENT_WELL) input.agenda.filter { it.success } else emptyList()
        val reply = llmCall { llm.eveningTurn(requests.eveningTurn(stage!!, agenda, userText, input.historySummary, ctx)) }
            ?: return true
        if (reply.dangerSignal) {
            interrupt()
            return false
        }
        if (reply.isLegalQuestion) {
            say(legal.reply(LegalKind.LEGAL, ctx), TurnType.LAWYER_REDIRECT)
            return true
        }
        val marker = reply.aboutScenario || q.item != null
        val text = reply.text.trim()
        if (text.isEmpty()) return true
        when (reply.kind) {
            TurnKind.POSITIVE -> if (sayLlmOrDrop(text, TurnType.POSITIVE, marker)) positive()
            TurnKind.REMARK -> remark(text, marker)
            TurnKind.ANSWER -> say(text, TurnType.ANSWER, TextType.ANSWER, TextSourceEvening.LLM, marker)
            TurnKind.QUESTION -> {
                // Одно уточнение на вопрос: ответ на него LLM уже не передаётся.
                val shown = sayAndGet(text, TurnType.QUESTION, TextType.QUESTION, TextSourceEvening.LLM, marker, awaits = true)
                    ?: return true
                current = Question(QuestionKind.FOLLOW_UP, shown, q.item)
                return false
            }
        }
        return true
    }

    /** Разбор описанной ситуации (12.6, 12.7). `false` — диалог прерван. */
    private suspend fun onSituation(text: String): Boolean {
        val description = text.take(MAX_SITUATION_CHARS)
        userAnswers += description
        val reply = llmCall { llm.analyzeSituation(requests.situation(description, input.historySummary, ctx)) }
        if (reply != null) {
            if (reply.dangerSignal) {
                interrupt()
                return false
            }
            if (reply.isLegalQuestion) {
                say(legal.reply(LegalKind.LEGAL, ctx), TurnType.LAWYER_REDIRECT)
                return true
            }
            val advice = reply.advice.trim()
            val v = if (advice.isEmpty()) MISSING_SAFE_ACTION
            else violation(advice, TextType.ANSWER, fromLlm = true, marker = true)
                ?: if (!format.containsAction(advice, ctx.language)) MISSING_SAFE_ACTION else null
            if (v == null) {
                emitTurn(advice, TurnType.ANSWER, TextSourceEvening.LLM)
                record(RecordEvent.Situation(SituationEntry(clock.timestamp(), description, advice, TextSourceEvening.LLM)))
                return true
            }
            replacement(TextType.ANSWER, v)
        }
        val base = advisor.baseAdvice(description, ctx)
        val shown = sayAndGet(base, TurnType.ANSWER, TextType.ANSWER)
        record(RecordEvent.Situation(SituationEntry(clock.timestamp(), description, shown ?: "", TextSourceEvening.BASE_MODE)))
        return true
    }

    /** Ответ на вопрос этапа 4 (12.8, 12.10). `false` — диалог прерван. */
    private suspend fun onUserQuestion(text: String): Boolean {
        val question = text.take(MAX_QUESTION_CHARS)
        userAnswers += question
        val reply = llmCall { llm.eveningTurn(requests.eveningTurn(Stage.QUESTIONS, input.agenda, question, input.historySummary, ctx)) }
        if (reply == null) {
            say(text("noAnswer"), TurnType.ANSWER)
            return true
        }
        if (reply.dangerSignal) {
            interrupt()
            return false
        }
        if (reply.isLegalQuestion) {
            say(legal.reply(LegalKind.LEGAL, ctx), TurnType.LAWYER_REDIRECT)
            return true
        }
        val answer = reply.text.trim()
        when {
            answer.isEmpty() -> say(text("noAnswer"), TurnType.ANSWER)
            reply.kind == TurnKind.REMARK -> if (!remark(answer, reply.aboutScenario)) say(text("noAnswer"), TurnType.ANSWER)
            reply.kind == TurnKind.POSITIVE -> {
                if (sayLlmOrDrop(answer, TurnType.POSITIVE, reply.aboutScenario)) positive() else say(text("noAnswer"), TurnType.ANSWER)
            }
            else -> say(answer, TurnType.ANSWER, TextType.ANSWER, TextSourceEvening.LLM, reply.aboutScenario)
        }
        return true
    }

    private suspend fun afterUserQuestion() {
        userQuestions++
        if (userQuestions >= MAX_USER_QUESTIONS) askNext()
    }

    private fun explainWhy(q: Question?) {
        val triggers = input.todayRecords.filterIsInstance<ActiveSessionRecord>().flatMap { it.triggers }
            .filter { it.outcome == TriggerOutcome.SPOKEN }
        val item = q?.item
        val trigger: TriggerEntry? = item?.let { i -> triggers.lastOrNull { it.scenarioId == i.scenarioId.value && it.at == i.at } }
            ?: triggers.maxByOrNull { it.at.epochSeconds }
        val scenario = trigger?.let { library.byId(ScenarioId(it.scenarioId)) }
        if (trigger == null || scenario == null) {
            say(text("noAnswer"), TurnType.WHY_EXPLANATION)
            return
        }
        say(why.explain(trigger, scenario, ctx), TurnType.WHY_EXPLANATION)
    }

    /** Этап 5: План_на_завтра через LLM с проверкой 13.3, иначе Базовый_режим (13.1, 13.2). */
    private suspend fun buildPlan() {
        val firedNonGreen = input.agenda.filter { it.level > Level.GREEN }
            .mapNotNull { library.byId(it.scenarioId) }.distinctBy { it.id }
        val now = clock.now()
        var result: TomorrowPlan? = null
        val answers = userAnswers.joinToString("\n").take(MAX_SITUATION_CHARS)
        val reply = llmCall { llm.planTomorrow(requests.plan(input.agenda, answers, input.historySummary, ctx)) }
        if (reply != null) {
            if (checker.checkPlan(reply, ctx, firedNonGreen)) {
                val recs = reply.recommendations.map { Recommendation.of(it.text.trim(), ctx.language, it.scenarioId?.let(::ScenarioId)) }
                val valid = recs.none { input.excluded.isExcluded(it.id, now) } && recs.distinctBy { it.id }.size == recs.size
                if (valid) result = TomorrowPlan(recs, input.callRole, reply.avoid.map { it.trim() }, TextSourceEvening.LLM)
            }
            if (result == null) replacement(TextType.RECOMMENDATION, PLAN_REJECTED)
        }
        var noRecommendations = false
        if (result == null) {
            val fired = input.agenda.mapNotNull { item -> library.byId(item.scenarioId)?.let { Match(it, item.level, emptySet()) } }
            val outcome = planBuilder.build(fired, input.patterns, input.excluded, input.callRole, ctx, now)
            result = outcome.plan
            noRecommendations = outcome is PlanOutcome.NoRecommendations
        }
        plan = result
        say(text("planIntro"), TurnType.ANSWER)
        record(RecordEvent.Plan(clock.timestamp(), result.toRecord()))
        out += DialogueEffect.SavePlan(result, noRecommendations)
    }

    private fun complete(signed: Boolean) {
        val s6 = summary ?: return
        awaitingSignature = false
        record(RecordEvent.Summary(clock.timestamp(), DaySummaryRecord(s6, signature = null, unsigned = true)))
        say(text("closing"), TurnType.ANSWER)
        finished = true
        out += DialogueEffect.SaveRecord(buildRecord(CloseReason.DIALOGUE_COMPLETED), signSummary = signed)
    }

    private fun finish(reason: CloseReason) {
        val s6 = summary
        if (s6 != null && events.none { it is RecordEvent.Summary }) {
            record(RecordEvent.Summary(clock.timestamp(), DaySummaryRecord(s6, signature = null, unsigned = true)))
        }
        awaitingSignature = false
        finished = true
        current = null
        queue.clear()
        out += DialogueEffect.SaveRecord(buildRecord(reason), signSummary = false)
    }

    private suspend fun skip() {
        if (current == null) return
        emitUserTurn(null, skipped = true)
        askNext()
    }

    private fun notRecognized() {
        // 12.15: вопрос не засчитывается как пропущенный и остаётся текущим.
        say(text("notRecognized"), TurnType.ANSWER)
    }

    private fun interrupt() {
        interrupted = true
        awaitingSignature = false
        current = null
        queue.clear()
        out += DialogueEffect.Escalate(ScenarioId(DANGER_SCENARIO))
        support()
    }

    /** После сигнала опасности агент говорит только фразы поддержки 18.8. */
    private fun support() {
        val phrases = ctx.pack.lists.supportPhrases
        if (phrases.isEmpty()) return
        say(phrases[supportIndex % phrases.size], TurnType.SUPPORT)
        supportIndex++
    }

    // ---- баланс 4:1 ----

    private fun positive() {
        balance.onPositive()
        record(RecordEvent.Positive(clock.timestamp()))
    }

    /** Замечание из LLM: фильтр, затем баланс 4:1 (11.5). `true` — показано. */
    private fun remark(text: String, marker: Boolean): Boolean {
        val v = violation(text, TextType.ANSWER, fromLlm = true, marker = marker)
        if (v != null) {
            replacement(TextType.ANSWER, v)
            return false
        }
        if (!balance.tryRemark()) return false
        emitTurn(text, TurnType.REMARK, TextSourceEvening.LLM)
        record(RecordEvent.Remark(clock.timestamp()))
        return true
    }

    // ---- реплики ----

    /** Показ реплики после Response_Filter; при отказе — Нейтральная_резервная_формулировка. `true` — показан исходный текст. */
    private fun say(
        text: String,
        type: TurnType,
        textType: TextType = TextType.ANSWER,
        source: TextSourceEvening = TextSourceEvening.BASE_MODE,
        marker: Boolean = false,
        awaits: Boolean = false,
    ): Boolean = sayAndGet(text, type, textType, source, marker, awaits) == text

    private fun sayAndGet(
        text: String,
        type: TurnType,
        textType: TextType = TextType.ANSWER,
        source: TextSourceEvening = TextSourceEvening.BASE_MODE,
        marker: Boolean = false,
        awaits: Boolean = false,
    ): String? {
        val v = violation(text, textType, fromLlm = source == TextSourceEvening.LLM, marker = marker)
        if (v == null) {
            emitTurn(text, type, source, awaits)
            return text
        }
        replacement(textType, v)
        val fallback = ctx.pack.fallbacks.text(textType, ctx.addressForm)
        if (violation(fallback, textType, fromLlm = false, marker = false) != null) return null
        emitTurn(fallback, type, TextSourceEvening.BASE_MODE, awaits)
        return fallback
    }

    /** Реплика LLM, для которой нет подходящей резервной формулировки (похвала): при отказе фильтра не показывается. */
    private fun sayLlmOrDrop(text: String, type: TurnType, marker: Boolean): Boolean {
        val v = violation(text, TextType.ANSWER, fromLlm = true, marker = marker)
        if (v != null) {
            replacement(TextType.ANSWER, v)
            return false
        }
        emitTurn(text, type, TextSourceEvening.LLM)
        return true
    }

    private fun emitTurn(text: String, type: TurnType, source: TextSourceEvening, awaits: Boolean = false) {
        val turn = DialogueTurn(clock.timestamp(), Speaker.AGENT, type, text, skipped = false, source = source)
        out += DialogueEffect.ShowAgentTurn(turn, stage!!, awaits)
        record(RecordEvent.Turn(turn))
    }

    private fun userTurn(text: String) = emitUserTurn(text, skipped = false)

    private fun emitUserTurn(text: String?, skipped: Boolean) {
        record(RecordEvent.Turn(DialogueTurn(clock.timestamp(), Speaker.USER, TurnType.USER_REPLY, text, skipped, TextSourceEvening.USER)))
    }

    private fun violation(text: String, type: TextType, fromLlm: Boolean, marker: Boolean): String? = try {
        when (val r = filter.check(FilterInput(text, type, ctx.language, fromLlm, marker))) {
            FilterResult.Pass -> null
            is FilterResult.Reject -> r.violation.recordCategory()
        }
    } catch (e: Exception) {
        FILTER_UNAVAILABLE
    }

    private fun replacement(type: TextType, category: String) {
        record(RecordEvent.Replacement(ReplacementEvent(clock.timestamp(), type, category)))
    }

    private fun record(event: RecordEvent) {
        events += event
        out += DialogueEffect.RecordEventEffect(event)
    }

    private fun showBaseModeLabel() {
        if (baseLabelShown) return
        baseLabelShown = true
        out += DialogueEffect.ShowBaseModeLabel(text("baseModeLabel"))
    }

    private fun text(key: String): String = ctx.pack.templates.text(key, ctx.addressForm)

    private fun buildRecord(reason: CloseReason): EveningRecord {
        val open = RecordAssembler.build(OpenRecordHeader(input.recordId, RecordKind.EVENING, startedAt), events)
        return RecordAssembler.close(open, clock.timestamp(), reason) as EveningRecord
    }

    /** Вызов LLM с тайм-аутом 10 с (16.6); отказ переводит диалог в Базовый_режим до конца (12.17). */
    private suspend fun <T> llmCall(block: suspend () -> LlmResult<T>): T? {
        if (baseMode) return null
        val result = try {
            withTimeoutOrNull(llmTimeoutMs) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (result is LlmResult.Ok) return result.value
        baseMode = true
        showBaseModeLabel()
        return null
    }

    private suspend fun step(block: suspend () -> Unit): List<DialogueEffect> {
        out = mutableListOf()
        block()
        return out.toList()
    }

    companion object {
        const val MAX_INCIDENTS = 5
        const val MAX_USER_QUESTIONS = 3
        const val MAX_SITUATION_CHARS = 2000
        const val MAX_QUESTION_CHARS = 500
        const val DANGER_SCENARIO = "S11"
        const val PLAN_REJECTED = "PLAN_REJECTED"
        const val MISSING_SAFE_ACTION = "MISSING_SAFE_ACTION"
        const val FILTER_UNAVAILABLE = "FILTER_UNAVAILABLE"
    }
}
