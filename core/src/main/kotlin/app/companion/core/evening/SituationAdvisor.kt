package app.companion.core.evening

import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.risk.Match
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.signs.KeywordSignSource
import java.util.Locale

/**
 * Совет по описанию ситуации в Базовом_режиме (12.7): текст сопоставляется с фразами Признаков на устройстве,
 * затем показываются Безопасное_действие и Безопасное_бездействие совпавшего Сценария. Без совпадения —
 * шаблон `situationNoMatch` с предложением обсудить ситуацию с Куратором или Доверенным_лицом.
 * Текст описания не сохраняется и не передаётся.
 */
class SituationAdvisor(
    private val matcher: KeywordSignSource,
    private val scenarioMatcher: ScenarioMatcher,
) {
    /** Совпавший Сценарий или `null`. */
    fun match(text: String, language: Language): Match? = scenarioMatcher.select(matcher.detect(text, language))

    fun baseAdvice(text: String, ctx: DialogueContext): String {
        val t = ctx.pack.templates
        val noMatch = t.text(NO_MATCH_KEY, ctx.addressForm)
        val scenario = match(text, ctx.language)?.scenario ?: return noMatch
        val template = t.textOrNull(ADVICE_KEY, ctx.addressForm) ?: return noMatch
        val name = scenario.name[ctx.language] ?: return noMatch
        val action = scenario.safeAction[ctx.language] ?: return noMatch
        val inaction = scenario.safeInaction[ctx.language] ?: return noMatch
        return template
            .replace("{scenario}", name)
            .replace("{action}", inline(action))
            .replace("{inaction}", inline(inaction))
    }

    companion object {
        const val ADVICE_KEY = "situationAdvice"
        const val NO_MATCH_KEY = "situationNoMatch"

        /** Фраза внутри предложения: без конечной точки и со строчной первой буквой. */
        internal fun inline(phrase: String): String {
            val p = phrase.trim().trimEnd('.', '!', ' ')
            return p.replaceFirstChar { it.lowercase(Locale.ROOT) }
        }
    }
}
