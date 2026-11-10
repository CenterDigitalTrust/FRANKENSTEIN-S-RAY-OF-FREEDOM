package app.companion.core.evening

import app.companion.core.filter.TextType
import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.record.TriggerEntry

/**
 * Ответ на «почему ты так сказал?» (12.9). Объяснение строится на устройстве только по данным Записи_сессии:
 * название Сценария, текстовые метки Признаков, Уровень и правило общения, по которому выбрана Подсказка.
 */
class WhyExplainer {

    /** Реплика Пользователя содержит фразу из списка `whyPhrases` Выбранного_языка. */
    fun isWhyQuestion(text: String, ctx: DialogueContext): Boolean =
        PhraseMatcher(ctx.pack.lists.whyPhrases).containsAny(text)

    fun explain(trigger: TriggerEntry, scenario: Scenario, ctx: DialogueContext): String {
        val t = ctx.pack.templates
        val form = ctx.addressForm
        val template = t.textOrNull(TEMPLATE_KEY, form)
        val level = t.textOrNull(levelKey(trigger.level), form)
        val rule = t.textOrNull(ruleKey(trigger.level), form)
        val name = scenario.name[ctx.language] ?: scenario.name[Language.EN]
        if (template == null || level == null || rule == null || name == null) {
            return ctx.pack.fallbacks.text(TextType.ANSWER, form)
        }
        return template
            .replace("{scenario}", name)
            .replace("{signs}", trigger.signLabels.joinToString(", "))
            .replace("{level}", level)
            .replace("{rule}", rule)
    }

    companion object {
        const val TEMPLATE_KEY = "whyExplanation"

        fun levelKey(level: Level): String = when (level) {
            Level.GREEN -> "levelGreen"
            Level.YELLOW -> "levelYellow"
            Level.ORANGE -> "levelOrange"
            Level.RED -> "levelRed"
        }

        /** Правило общения по Уровню: зелёный — похвала, красный — эскалация, иначе — формула Подсказки 11.3. */
        fun ruleKey(level: Level): String = when (level) {
            Level.GREEN -> "rulePraise"
            Level.RED -> "ruleEscalation"
            Level.YELLOW, Level.ORANGE -> "ruleSafeAction"
        }
    }
}
