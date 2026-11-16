package app.companion.speech

import app.companion.core.model.Language

/** Вибрация текстового уведомления вместо речи: в пределах 200–500 мс (8.7). */
const val FALLBACK_VIBRATION_MS = 300L

/** События синтеза. Могут приходить с любого потока. */
interface TtsListener {
    fun onStart(utteranceId: String)

    /** Начало слова: [start] — индекс символа в тексте, переданном в [TtsEngine.speak]. */
    fun onRangeStart(utteranceId: String, start: Int)

    fun onDone(utteranceId: String)

    fun onError(utteranceId: String)
}

/** Движок синтеза речи (Android `TextToSpeech`). Вызывается только с главного потока. */
interface TtsEngine {
    /** Начинает инициализацию; [onReady] вызывается один раз с любого потока. */
    fun init(listener: TtsListener, onReady: (Boolean) -> Unit)

    /** Ставит язык по тегу локали; `false` — голоса для языка нет. */
    fun setLanguage(localeTag: String): Boolean

    /** Начинает речь с заменой очереди; [volume] 0..1, [rate] 0,5..2,0. `false` — запрос отклонён. */
    fun speak(text: String, utteranceId: String, volume: Float, rate: Float): Boolean

    fun stop()

    fun shutdown()
}

enum class FocusRequestResult { GRANTED, DELAYED, FAILED }

enum class FocusChange {
    GAIN,

    /** Временная потеря: звонок, навигатор, приглушение. */
    TRANSIENT_LOSS,

    /** Другое приложение забрало вывод насовсем. */
    LOSS,
}

/** Аудиофокус на время одной Подсказки. Вызывается только с главного потока. */
interface AudioFocus {
    /** [onChange] может вызываться с любого потока, пока фокус не отпущен через [abandon]. */
    fun request(onChange: (FocusChange) -> Unit): FocusRequestResult

    fun abandon()
}

/** Показ Подсказки текстовым уведомлением с вибрацией [FALLBACK_VIBRATION_MS] (8.7, 8.8). */
fun interface PromptFallbackNotifier {
    /** `true` — уведомление показано. */
    fun show(text: String, language: Language): Boolean
}

/** Громкость в процентах и скорость речи из настроек (8.5); значения обрезаются по `VoiceSettings`. */
data class VoiceParams(val volumePercent: Int, val rate: Float)

/** Текущие настройки голоса; читаются в начале каждой Подсказки (8.6). */
fun interface VoicePreferences {
    fun current(): VoiceParams
}
