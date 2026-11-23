package app.companion.core.speech

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.lang.LanguagePack
import app.companion.core.model.AddressForm

/** Режим звука устройства (`AudioManager.getRingerMode()`). Приложение его только читает (8.10). */
enum class RingerMode { NORMAL, VIBRATE, SILENT }

/**
 * Состояние устройства в момент публикации или перепубликации Тихого_уведомления_подсказки.
 * [locked] = `isKeyguardLocked() || !isInteractive()`: выключенный экран считается заблокированным (конфликт 9).
 * [dndActive] = `getCurrentInterruptionFilter() != INTERRUPTION_FILTER_ALL`.
 */
data class DeviceAlertState(val locked: Boolean, val ringer: RingerMode, val dndActive: Boolean)

/**
 * Канал уведомлений Подсказок (конфликт 10). Звук и вибрацию на Android 8+ задаёт канал:
 * [PROMPTS] — короткий звук около 0,5 с и вибрация 300 мс; [PROMPTS_QUIET] — без звука, вибрация 300 мс.
 */
enum class PromptChannel { PROMPTS, PROMPTS_QUIET }

/**
 * Ожидаемая вибрация уведомления (8.9, 8.10, 8.13).
 * [ON] — вибрация канала 300 мс; [OFF] — вибрации нет; [BY_DND_POLICY] — решают системные настройки
 * «Не беспокоить» для канала (О11 открыт, приложение их не обходит).
 */
enum class PromptVibration { ON, OFF, BY_DND_POLICY }

/**
 * Содержимое одной публикации Тихого_уведомления_подсказки.
 * [sound] и [vibration] — ожидаемый итог для Пользователя. На Android их обеспечивают канал, [alert]
 * (`setOnlyAlertOnce`) и система: в `RINGER_MODE_SILENT` система не вибрирует даже для канала с вибрацией.
 * [toString] не содержит текста Подсказки, чтобы текст не попал в журналы.
 */
data class PromptNotificationSpec(
    val channel: PromptChannel,
    /** Нейтральный заголовок на Выбранном_языке («Подсказка от Спутника»). */
    val title: String,
    /** Полный текст Подсказки; `null`, пока устройство заблокировано (8.11). */
    val text: String?,
    /** Публичная версия для экрана блокировки: тот же нейтральный заголовок, без текста. */
    val publicTitle: String,
    /** `false` при перепубликации: `setOnlyAlertOnce(true)`, без повторного звука и вибрации. */
    val alert: Boolean,
    val sound: Boolean,
    val vibration: PromptVibration,
) {
    override fun toString(): String =
        "PromptNotificationSpec(channel=$channel, text=${if (text == null) "none" else "${text.length} chars"}, " +
            "alert=$alert, sound=$sound, vibration=$vibration)"
}

/** Решения О12 и 8.10, 8.13 для Тихого_уведомления_подсказки (конфликты 9, 10). */
object SilentPromptPolicy {

    /** Нейтральный заголовок из языкового набора; одинаков для обеих форм обращения. */
    fun neutralTitle(pack: LanguagePack): String =
        pack.templates.text(BaseModeTemplates.PROMPT_NOTIFICATION_TITLE, AddressForm.INFORMAL)

    /**
     * channel = PROMPTS ⇔ ringer == NORMAL ∧ ¬dndActive; text = promptText ⇔ ¬locked.
     * Звук только при `alert` в канале PROMPTS. Вибрация при `alert`: в обычном режиме и в режиме вибрации есть,
     * в полностью беззвучном нет, в «Не беспокоить» по системной политике; полностью беззвучный режим важнее DND.
     */
    fun spec(promptText: String, neutralTitle: String, state: DeviceAlertState, alert: Boolean): PromptNotificationSpec {
        val channel = if (state.ringer == RingerMode.NORMAL && !state.dndActive) PromptChannel.PROMPTS else PromptChannel.PROMPTS_QUIET
        val vibration = when {
            !alert -> PromptVibration.OFF
            state.ringer == RingerMode.SILENT -> PromptVibration.OFF
            state.dndActive -> PromptVibration.BY_DND_POLICY
            else -> PromptVibration.ON
        }
        return PromptNotificationSpec(
            channel = channel,
            title = neutralTitle,
            text = if (state.locked) null else promptText,
            publicTitle = neutralTitle,
            alert = alert,
            sound = alert && channel == PromptChannel.PROMPTS,
            vibration = vibration,
        )
    }
}
