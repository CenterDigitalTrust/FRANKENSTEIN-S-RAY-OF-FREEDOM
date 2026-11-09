package app.companion.core.evening

import app.companion.core.filter.FormVariants
import app.companion.core.model.AddressForm

/** Шаблоны вечернего диалога в Базовом_режиме (12.17), по ключу и форме обращения. */
data class BaseModeTemplates(val templates: Map<String, FormVariants>) {

    fun has(key: String): Boolean = key in templates

    /** Текст шаблона; при отсутствии формы на «вы» возвращается форма на «ты». */
    fun text(key: String, form: AddressForm): String =
        (templates[key] ?: throw NoSuchElementException("Unknown template: $key")).text(form)

    companion object {
        /** Ключи, без которых язык не считается полным (19.5). */
        val REQUIRED_KEYS: List<String> = listOf(
            "baseModeLabel", "greeting", "rateDay", "rateDayRepeat", "successesIntro", "noIncidentsPositive",
            "whatWentWell", "whatMatters", "incidentIntro", "incidentSituation", "incidentFeeling", "incidentAction",
            "incidentDifferently", "describeSituation", "situationNoMatch", "patternNote", "questionsInvite",
            "noAnswer", "punishmentRedirect", "notRecognized", "planIntro", "generalRecommendation",
            "callTomorrow", "avoidIntro", "summaryIntro", "closing",
        )
    }
}
