package app.companion.core.evening

import app.companion.core.lang.LanguagePack
import app.companion.core.lang.LegalKind
import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language

/**
 * Правовые вопросы вечернего диалога (11.6, 11.7). Агент не юрист: на правовой вопрос он отвечает только
 * перенаправлением к адвокату из `lawyerRedirects`, на вопрос о наказании — шаблоном `punishmentRedirect`.
 * Правовой оценки и обещания исхода в ответе нет; LLM для ответа не вызывается.
 */
class LegalRouter(packs: Map<Language, LanguagePack>) {
    private val matchers: Map<Language, Map<LegalKind, PhraseMatcher>> = packs.mapValues { (_, pack) ->
        LegalKind.entries.associateWith { kind ->
            PhraseMatcher(pack.lists.legalTopics.filter { it.kind == kind }.map { it.phrase })
        }
    }

    /**
     * Тема вопроса: [LegalKind.PUNISHMENT], если есть фраза о наказании; [LegalKind.LEGAL], если есть другая
     * правовая фраза или LLM_Client классифицировал вопрос как правовой ([llmLegal]); иначе `null`.
     */
    fun classify(text: String, language: Language, llmLegal: Boolean = false): LegalKind? {
        val byKind = matchers[language].orEmpty()
        return when {
            byKind[LegalKind.PUNISHMENT]?.containsAny(text) == true -> LegalKind.PUNISHMENT
            byKind[LegalKind.LEGAL]?.containsAny(text) == true -> LegalKind.LEGAL
            llmLegal -> LegalKind.LEGAL
            else -> null
        }
    }

    /** Ответ на правовой вопрос в выбранной форме обращения. */
    fun reply(kind: LegalKind, ctx: DialogueContext): String = when (kind) {
        LegalKind.LEGAL -> ctx.pack.lists.lawyerRedirects.first()
        LegalKind.PUNISHMENT -> ctx.pack.templates.textOrNull(PUNISHMENT_KEY, ctx.addressForm)
            ?: ctx.pack.lists.lawyerRedirects.first()
    }

    companion object {
        const val PUNISHMENT_KEY = "punishmentRedirect"
    }
}
