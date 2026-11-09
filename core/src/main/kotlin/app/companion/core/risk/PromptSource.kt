package app.companion.core.risk

import app.companion.core.escalation.EscalationPolicy
import app.companion.core.escalation.HelpContacts
import app.companion.core.filter.FORMAT_UNAVAILABLE_CATEGORY
import app.companion.core.filter.FilterInput
import app.companion.core.filter.FilterResult
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.filter.TextType
import app.companion.core.filter.recordCategory
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.llm.LlmResult
import app.companion.core.llm.LlmTimeouts
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.PromptVariants
import app.companion.core.model.SignId
import app.companion.core.record.ReplacementEvent
import app.companion.core.time.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Источник текста дневной Подсказки (10.7): LLM или Статическая_подсказка. */
@Serializable
enum class TextSource { LLM, STATIC }

/** Итог выбора текста дневной Подсказки. */
sealed interface PromptOutcome {
    /** События замены, накопленные при выборе текста (17.7). */
    val replacements: List<ReplacementEvent>

    /** Текст прошёл фильтр и формат; его можно передать в Voice_Output. */
    data class Speak(
        val text: String,
        val source: TextSource,
        override val replacements: List<ReplacementEvent>,
    ) : PromptOutcome

    /** Статическая_подсказка тоже нарушает формат: Подсказка не произносится (10.4). */
    data class RejectedFormat(override val replacements: List<ReplacementEvent>) : PromptOutcome
}

/**
 * Текст дневной Подсказки по Требованию 16: ответ LLM_Client (тайм-аут 3 с), проверенный Response_Filter
 * (бюджет 300 мс, маркеры предположения 11.1) и FormatChecker (23.1); иначе Статическая_подсказка
 * выбранного Сценария в форме обращения Пользователя (11.4); если и её отклонил фильтр — Нейтральная_
 * резервная_формулировка Подсказки (17.6); если итоговый текст нарушает формат — [PromptOutcome.RejectedFormat].
 * Повторных запросов к LLM нет (16.6). Для красного Уровня LLM не вызывается.
 */
class PromptSource(
    private val llm: LlmClient,
    private val filter: ResponseFilter,
    private val format: FormatChecker,
    private val requestBuilder: LlmRequestBuilder,
    private val helpContacts: () -> HelpContacts,
    private val policy: EscalationPolicy = EscalationPolicy(),
    private val llmTimeoutMs: Long = LlmTimeouts.DAYTIME_MS,
    private val filterBudget: Duration = 300.milliseconds,
) {
    suspend fun dayPrompt(match: Match, signs: Set<SignId>, ctx: DialogueContext, now: Timestamp): PromptOutcome {
        val replacements = mutableListOf<ReplacementEvent>()
        if (match.level != Level.RED) {
            val text = requestLlm(match, signs, ctx, now)?.trim()
            if (text != null) {
                val violation = llmViolation(text, match.level, ctx)
                if (violation == null) return PromptOutcome.Speak(text, TextSource.LLM, emptyList())
                replacements += ReplacementEvent(now, TextType.PROMPT, violation)
            }
        }
        return staticOutcome(match, ctx, now, replacements)
    }

    /**
     * Статическая_подсказка Сценария в выбранной форме обращения. `{helpline_number}` заменяется номером
     * линии помощи из Конфигурации_контактов_помощи (18.12); без номера берётся вариант без номера (18.13).
     */
    fun staticPrompt(match: Match, ctx: DialogueContext): String {
        val scenario = match.scenario
        val text = variants(scenario.staticPrompt, ctx.language)?.forForm(ctx.addressForm) ?: return fallback(ctx)
        if (HELPLINE_PLACEHOLDER !in text) return text
        val number = policy.helplineForPrompt(helpContacts())
        if (number != null) return text.replace(HELPLINE_PLACEHOLDER, number)
        val without = scenario.staticPromptWithoutHelpline?.let { variants(it, ctx.language) }
        return without?.forForm(ctx.addressForm)?.takeIf { HELPLINE_PLACEHOLDER !in it } ?: fallback(ctx)
    }

    private suspend fun requestLlm(match: Match, signs: Set<SignId>, ctx: DialogueContext, now: Timestamp): String? {
        val payload = requestBuilder.daytime(match, signs, ctx, now)
        val result = try {
            withTimeoutOrNull(llmTimeoutMs) { llm.daytimePrompt(payload) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // ошибка клиента равна Базовому_режиму (16.6)
        }
        return (result as? LlmResult.Ok)?.value?.text?.takeIf { it.isNotBlank() }
    }

    private suspend fun llmViolation(text: String, level: Level, ctx: DialogueContext): String? =
        filterViolation(text, ctx, fromLlm = true, requireMarker = level != Level.GREEN) ?: formatViolation(text, ctx)

    private suspend fun staticOutcome(
        match: Match,
        ctx: DialogueContext,
        now: Timestamp,
        replacements: MutableList<ReplacementEvent>,
    ): PromptOutcome {
        var text = staticPrompt(match, ctx)
        val rejected = filterViolation(text, ctx, fromLlm = false, requireMarker = false)
        if (rejected != null) {
            replacements += ReplacementEvent(now, TextType.PROMPT, rejected)
            text = fallback(ctx)
            if (filterViolation(text, ctx, fromLlm = false, requireMarker = false) != null) {
                return PromptOutcome.RejectedFormat(replacements.toList())
            }
        }
        return if (formatViolation(text, ctx) == null) {
            PromptOutcome.Speak(text, TextSource.STATIC, replacements.toList())
        } else {
            PromptOutcome.RejectedFormat(replacements.toList())
        }
    }

    private suspend fun filterViolation(text: String, ctx: DialogueContext, fromLlm: Boolean, requireMarker: Boolean): String? {
        val input = FilterInput(text, TextType.PROMPT, ctx.language, fromLlm, requireMarker)
        return when (val r = filter.checkWithin(input, filterBudget)) {
            FilterResult.Pass -> null
            is FilterResult.Reject -> r.violation.recordCategory()
        }
    }

    private fun formatViolation(text: String, ctx: DialogueContext): String? = try {
        format.checkPrompt(text, ctx.language).violations.firstOrNull()?.recordCategory()
    } catch (e: Exception) {
        FORMAT_UNAVAILABLE_CATEGORY
    }

    private fun variants(map: Map<Language, PromptVariants>, language: Language): PromptVariants? =
        map[language] ?: map[Language.EN]

    private fun fallback(ctx: DialogueContext): String = ctx.pack.fallbacks.text(TextType.PROMPT, ctx.addressForm)

    companion object {
        const val HELPLINE_PLACEHOLDER = "{helpline_number}"
    }
}
