package app.companion.core.settings

/** Маскирование API-ключа для экрана настроек (16.3): видны только последние 4 символа. */
object ApiKeyMasker {
    const val MASK = "••••"
    private const val VISIBLE = 4

    /** Пустой ключ — пустая строка; короче 4 символов — только маска; иначе «••••» + последние 4 символа. */
    fun mask(key: String): String {
        val k = key.trim()
        return when {
            k.isEmpty() -> ""
            k.length < VISIBLE -> MASK
            else -> MASK + k.takeLast(VISIBLE)
        }
    }
}
