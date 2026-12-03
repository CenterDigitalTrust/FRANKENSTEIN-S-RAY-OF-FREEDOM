package app.companion.core.platform

/** Раскрытие облачного распознавания речи для Android 11–12 (1.14, 25.9, Д14). */
object SpeechDisclosure {
    /** Гарантия распознавания только на устройстве есть лишь на API 33+. Ниже — нужно предупреждение. */
    fun requiresCloudDisclosure(sdkInt: Int): Boolean = sdkInt < 33
}
