package app.companion.core.evening

/** Этап вечернего диалога (12.x): номер передаётся в LLM как служебное поле `eveningStage`. */
enum class Stage(val number: Int) { RATING(1), WENT_WELL(2), DIFFICULT(3), QUESTIONS(4), PLAN(5), SUMMARY(6) }
