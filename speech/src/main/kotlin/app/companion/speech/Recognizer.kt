package app.companion.speech

/** Вид ошибки распознавателя после разбора кода `SpeechRecognizer.ERROR_*`. */
enum class RecognizerErrorKind {
    /** NO_MATCH или SPEECH_TIMEOUT: штатное окончание сеанса, не ошибка по 7.3/7.5. */
    NORMAL_END,

    /** Микрофон занят другим приложением или звонком (5.8). */
    MIC_BUSY,

    /** Офлайн-модель Выбранного_языка недоступна (7.4). */
    LANGUAGE_UNAVAILABLE,

    /** Прочие сбои: считаются по [app.companion.core.speech.RecognizerRetryPolicy] (7.3, 7.5). */
    FAILURE,
}

/** События распознавателя. Вызываются на главном потоке. */
interface RecognizerListener {
    /** Промежуточный результат текущей фразы (накопительный). */
    fun onPartial(text: String)

    /** Окончательный результат фразы или сегмента. */
    fun onFinal(text: String)

    /** Уровень громкости в дБ из `onRmsChanged` (конфликт 1 дизайна). */
    fun onRms(rmsDb: Float)

    /** Сеанс закончился штатно (`onResults` без сегментов или `onEndOfSegmentedSession`). */
    fun onSessionEnded()

    fun onError(kind: RecognizerErrorKind)
}

/** Тонкая обёртка над `SpeechRecognizer`. Все методы вызываются только на главном потоке. */
interface Recognizer {
    fun start(localeTag: String, listener: RecognizerListener)

    fun cancel()

    fun destroy()
}
