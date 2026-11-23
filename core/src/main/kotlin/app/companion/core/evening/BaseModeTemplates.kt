package app.companion.core.evening

import app.companion.core.filter.FormVariants
import app.companion.core.model.AddressForm

/** Шаблоны вечернего диалога в Базовом_режиме (12.17), по ключу и форме обращения. */
data class BaseModeTemplates(val templates: Map<String, FormVariants>) {

    fun has(key: String): Boolean = key in templates

    /** Текст шаблона; при отсутствии формы на «вы» возвращается форма на «ты». */
    fun text(key: String, form: AddressForm): String =
        (templates[key] ?: throw NoSuchElementException("Unknown template: $key")).text(form)

    /** Текст шаблона или `null`, если ключа нет (для необязательных ключей [OPTIONAL_KEYS]). */
    fun textOrNull(key: String, form: AddressForm): String? = templates[key]?.text(form)

    companion object {
        /**
         * Необязательные ключи вечерних помощников (16.1). Их отсутствие не делает язык неполным:
         * помощники тогда используют Нейтральную_резервную_формулировку.
         */
        val OPTIONAL_KEYS: List<String> = listOf(
            "situationAdvice", "whyExplanation", "levelGreen", "levelYellow", "levelOrange", "levelRed",
            "ruleSafeAction", "rulePraise", "ruleEscalation",
        )

        /**
         * Нейтральный заголовок Тихого_уведомления_подсказки (8.11), например «Подсказка от Спутника».
         * Не вечерний шаблон, но хранится в `templates`, чтобы язык без заголовка считался неполным (19.5).
         */
        const val PROMPT_NOTIFICATION_TITLE: String = "promptNotificationTitle"

        /**
         * Предложение связаться с Куратором на оранжевом Уровне (18.3): одно предложение, мягкий тон, без обещаний исхода.
         * Произносится в Приватный_аудиовывод или показывается текстом в уведомлении с Кнопкой_звонка «Куратор».
         */
        const val CURATOR_OFFER: String = "curatorOffer"

        /** Ключи, без которых язык не считается полным (19.5). */
        val REQUIRED_KEYS: List<String> = listOf(
            "baseModeLabel", "greeting", "rateDay", "rateDayRepeat", "successesIntro", "noIncidentsPositive",
            "whatWentWell", "whatMatters", "incidentIntro", "incidentSituation", "incidentFeeling", "incidentAction",
            "incidentDifferently", "describeSituation", "situationNoMatch", "patternNote", "questionsInvite",
            "noAnswer", "punishmentRedirect", "notRecognized", "planIntro", "generalRecommendation",
            "callTomorrow", "avoidIntro", "summaryIntro", "closing", PROMPT_NOTIFICATION_TITLE, CURATOR_OFFER,
        )
    }
}
