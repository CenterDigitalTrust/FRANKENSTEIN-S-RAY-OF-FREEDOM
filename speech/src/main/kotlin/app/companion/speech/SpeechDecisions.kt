package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.RecognizerEnd
import app.companion.core.speech.RecognizerRetryPolicy
import app.companion.core.speech.RetryDecision

/** Тег локали распознавателя для Выбранного_языка; `null` — язык не поддерживается распознаванием. */
fun recognizerLocaleTag(language: Language): String? = when (language.tag.lowercase()) {
    "uk" -> "uk-UA"
    "ru" -> "ru-RU"
    "en" -> "en-US"
    else -> null
}

/** Что делать движку после ошибки распознавателя. */
sealed interface EngineAction {
    /** Перезапустить через [afterMs] мс; [recreate] — пересоздать распознаватель. */
    data class Restart(val afterMs: Long, val recreate: Boolean) : EngineAction

    /** Микрофон занят: статус MIC_BUSY, новая попытка через [retryMs] мс без счёта неудач (5.8). */
    data class WaitForMic(val retryMs: Long) : EngineAction

    /** Офлайн-модели языка нет (7.4). */
    data object LanguageUnavailable : EngineAction

    /** Три сбоя подряд: до конца сессии без распознавания (7.5). */
    data object GiveUp : EngineAction
}

/** Повтор попытки при занятом микрофоне: возобновление не позже 5 с после освобождения (5.8). */
const val MIC_BUSY_RETRY_MS = 2_000L

/** Решение после ошибки. NO_MATCH и SPEECH_TIMEOUT — штатное окончание, счётчик неудач не растёт. */
fun decideAfterError(kind: RecognizerErrorKind, policy: RecognizerRetryPolicy): EngineAction = when (kind) {
    RecognizerErrorKind.NORMAL_END -> policy.onEnd(RecognizerEnd.NO_MATCH).toAction(recreate = false)
    RecognizerErrorKind.FAILURE -> policy.onError().toAction(recreate = true)
    RecognizerErrorKind.MIC_BUSY -> EngineAction.WaitForMic(MIC_BUSY_RETRY_MS)
    RecognizerErrorKind.LANGUAGE_UNAVAILABLE -> EngineAction.LanguageUnavailable
}

private fun RetryDecision.toAction(recreate: Boolean): EngineAction = when (this) {
    is RetryDecision.Restart -> EngineAction.Restart(afterMs, recreate)
    RetryDecision.GiveUp -> EngineAction.GiveUp
}

/**
 * Превращает накопительные промежуточные результаты в непустые фрагменты без повторов (7.2).
 * Последнее слово промежуточного результата придерживается до следующего результата: оно ещё может измениться.
 * Хранит только слова текущей фразы в памяти и очищается на окончательном результате и [reset].
 */
class FragmentAssembler {
    private var emitted: List<String> = emptyList()

    /** Новый фрагмент из промежуточного результата или `null`. */
    fun partial(text: String): String? = emitNew(words(text).dropLast(1))

    /** Остаток окончательного результата или `null`; фраза закончена. */
    fun final(text: String): String? = emitNew(words(text)).also { emitted = emptyList() }

    fun reset() {
        emitted = emptyList()
    }

    private fun emitNew(words: List<String>): String? {
        var common = 0
        while (common < words.size && common < emitted.size && words[common] == emitted[common]) common++
        val fresh = words.drop(common)
        if (fresh.isEmpty()) return null
        emitted = words
        return fresh.joinToString(" ")
    }

    private fun words(text: String): List<String> = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
