package app.companion.core.llm

import app.companion.core.evening.AgendaItem
import app.companion.core.evening.Stage
import app.companion.core.lang.LanguagePack
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Localized
import app.companion.core.model.SignId
import app.companion.core.risk.Match
import app.companion.core.time.Timestamp
import app.companion.core.time.timeOfDay

/**
 * Собирает [LlmPayload] только из полей разрешённого перечня (16.5, 16.8) и правил общения (11.3).
 * Входные типы не несут кадров, аудио и расшифровок; метки Признаков берутся из Сценария, а не из речи.
 */
class LlmRequestBuilder(private val packs: Map<Language, LanguagePack>) {

    /** Дневная Подсказка по выбранному Сценарию; тайм-аут [DAYTIME_TIMEOUT_MS]. */
    fun daytime(match: Match, signs: Set<SignId>, ctx: DialogueContext, at: Timestamp): LlmPayload {
        val ids = match.matchedSigns + signs
        val labels = match.scenario.signs.filter { it.id in ids }.mapNotNull { localized(it.label, ctx.language) }
        return LlmPayload(
            task = LlmTask.DAYTIME_PROMPT,
            scenarioId = match.scenario.id.value,
            scenarioName = localized(match.scenario.name, ctx.language) ?: match.scenario.id.value,
            level = match.level,
            signLabels = labels,
            timeOfDay = at.timeOfDay(),
            language = ctx.language.tag,
            addressForm = ctx.addressForm,
            rules = rules(ctx, maxSentences = 2, requireAssumption = match.level != Level.GREEN),
        )
    }

    /** Реплика вечернего диалога на этапе [stage]; тайм-аут [EVENING_TIMEOUT_MS]. */
    fun eveningTurn(
        stage: Stage,
        agenda: List<AgendaItem>,
        userText: String?,
        summary: String?,
        ctx: DialogueContext,
    ): LlmPayload = LlmPayload(
        task = LlmTask.EVENING_TURN,
        language = ctx.language.tag,
        addressForm = ctx.addressForm,
        rules = rules(ctx, maxSentences = 2, requireAssumption = agenda.isNotEmpty()),
        userText = userText,
        historySummary = summary(summary),
        agenda = agenda.map(::toPayload),
        eveningStage = stage.number,
    )

    /** Разбор описанной Пользователем ситуации; тайм-аут [EVENING_TIMEOUT_MS]. */
    fun situation(userText: String, summary: String?, ctx: DialogueContext): LlmPayload = LlmPayload(
        task = LlmTask.SITUATION_ANALYSIS,
        language = ctx.language.tag,
        addressForm = ctx.addressForm,
        rules = rules(ctx, maxSentences = 3, requireAssumption = true),
        userText = userText,
        historySummary = summary(summary),
    )

    /** План_на_завтра по Повестке и ответам Пользователя; тайм-аут [EVENING_TIMEOUT_MS]. */
    fun plan(agenda: List<AgendaItem>, answers: String, summary: String?, ctx: DialogueContext): LlmPayload = LlmPayload(
        task = LlmTask.PLAN_TOMORROW,
        language = ctx.language.tag,
        addressForm = ctx.addressForm,
        rules = rules(ctx, maxSentences = 2, requireAssumption = false),
        userText = answers,
        historySummary = summary(summary),
        agenda = agenda.map(::toPayload),
        eveningStage = Stage.PLAN.number,
    )

    /** Тайм-аут ответа для задачи (16.6). */
    fun timeoutMillis(task: LlmTask): Long = LlmTimeouts.forTask(task)

    private fun rules(ctx: DialogueContext, maxSentences: Int, requireAssumption: Boolean): CommunicationRules {
        val lists = (packs[ctx.language] ?: ctx.pack).lists
        return CommunicationRules(
            maxSentences = maxSentences,
            actions = lists.actions.map { it.lemma },
            supports = lists.supports,
            requireAssumption = requireAssumption,
            forbidAccusations = true,
        )
    }

    private fun toPayload(item: AgendaItem) = AgendaItemPayload(
        scenarioId = item.scenarioId.value,
        scenarioName = item.scenarioName,
        level = item.level,
        signLabels = item.signLabels,
        timeOfDay = item.at.timeOfDay(),
    )

    private fun summary(s: String?): String? {
        if (s == null || s.length <= LlmPayload.MAX_HISTORY_SUMMARY) return s
        var end = LlmPayload.MAX_HISTORY_SUMMARY
        if (Character.isHighSurrogate(s[end - 1])) end--
        return s.substring(0, end)
    }

    private fun localized(text: Localized, language: Language): String? = text[language] ?: text[Language.EN]

    companion object {
        const val DAYTIME_TIMEOUT_MS: Long = LlmTimeouts.DAYTIME_MS
        const val EVENING_TIMEOUT_MS: Long = LlmTimeouts.EVENING_MS
    }
}
