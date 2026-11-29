package app.companion.core.speech

/** Публикация уведомления Подсказки под [id]: новая или перепубликация под тем же id. */
data class NotifyEffect(val id: Int, val spec: PromptNotificationSpec)

/**
 * Тексты активных Тихих_уведомлений_подсказки (8.11, 8.14, конфликт 9).
 * Полный текст хранится только в памяти этого объекта, не в уведомлении, пока устройство заблокировано,
 * и не в журналах. После завершения процесса тексты теряются, уведомления остаются нейтральными (ОД6).
 * Потокобезопасен: вызовы из публикации и из приёмников блокировки сериализуются.
 */
class PromptNotificationTracker(
    private val neutralTitle: () -> String,
    private val ids: IntRange = PROMPT_IDS,
) {
    init {
        require(!ids.isEmpty()) { "id range must not be empty" }
    }

    private val texts = LinkedHashMap<Int, String>()
    private var next = ids.first

    /** Новая Подсказка: новый id из [ids] по кругу и `alert = true`. */
    @Synchronized
    fun onPost(text: String, state: DeviceAlertState): NotifyEffect {
        val id = next
        next = if (next == ids.last) ids.first else next + 1
        texts.remove(id)
        texts[id] = text
        return NotifyEffect(id, SilentPromptPolicy.spec(text, neutralTitle(), state, alert = true))
    }

    /**
     * Смена блокировки (блокировка, выключение экрана, разблокировка): перепубликация каждого ещё активного id
     * с `alert = false` — без текста при блокировке, с полным текстом после разблокировки (8.11, 8.14).
     * [activeIds] — id из `getActiveNotifications()`. Закрытые Пользователем уведомления забываются
     * и снова не публикуются; id без текста в памяти (после перезапуска процесса) не трогаются.
     */
    @Synchronized
    fun onLockChanged(state: DeviceAlertState, activeIds: Set<Int>): List<NotifyEffect> {
        texts.keys.retainAll(activeIds)
        if (texts.isEmpty()) return emptyList()
        val title = neutralTitle()
        return texts.map { (id, text) -> NotifyEffect(id, SilentPromptPolicy.spec(text, title, state, alert = false)) }
    }

    /** Забывает текст [id]: система отказала в публикации, и уведомления под этим id нет (10.13). */
    @Synchronized
    fun forget(id: Int) {
        texts.remove(id)
    }

    /** Id, для которых в памяти есть текст (для проверок и для регистрации приёмников блокировки). */
    @Synchronized
    fun trackedIds(): Set<Int> = texts.keys.toSet()

    companion object {
        /** Диапазон id уведомлений Подсказок; не пересекается с индикатором датчиков (1001). */
        val PROMPT_IDS: IntRange = 2200..2999
    }
}
