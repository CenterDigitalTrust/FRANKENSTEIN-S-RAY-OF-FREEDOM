package app.companion.ui.settings

import app.companion.core.consent.ConsentState
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.HelpContacts
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.retention.RetentionPeriod
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.VoiceSettings
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow

/*
 * Зависимости экрана настроек. `:ui` зависит только от `:core`, поэтому здесь узкие интерфейсы,
 * а `:app` (задача 27.1) реализует их поверх `SettingsRepository`, `SecretStore`, `ConsentRepository`
 * (`:data`, задача 20.4), `DataStoreAudioDeviceAnswers` (задача 20.9), `ReminderController`,
 * `LlmClientSelector` и удаления данных (задача 20.6).
 */

/**
 * Значения настроек, видимые на экране (повторяет `app.companion.data.settings.Settings`).
 * API_ключа и номеров здесь нет: они только в [ApiKeySettings] и [ContactSettings].
 */
data class SettingsValues(
    val language: Language? = null,
    val addressForm: AddressForm = AddressForm.FORMAL,
    /** Время_вечернего_диалога, по умолчанию 21:00. */
    val eveningTime: LocalTime = DEFAULT_EVENING_TIME,
    /** Экран пояснения о точном будильнике уже показан при первой настройке напоминания (12.23). */
    val exactAlarmRationaleShown: Boolean = false,
    val textMode: Boolean = false,
    val ttsVolumePercent: Int = VoiceSettings.DEFAULT_VOLUME,
    val ttsRate: Float = VoiceSettings.DEFAULT_RATE,
    val retention: RetentionPeriod = RetentionPeriod.NONE,
    val appLock: Boolean = false,
    val openAiModel: String = DEFAULT_OPENAI_MODEL,
) {
    companion object {
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
        val DEFAULT_EVENING_TIME: LocalTime = LocalTime.of(21, 0)
        val Default = SettingsValues()
    }
}

/**
 * Хранение настроек (`SettingsRepository`). Сеттеры бросают исключение, если записать не удалось;
 * прежнее значение при этом сохраняется. Значения переживают перезапуск (8.6, 19.4).
 */
interface SettingsPreferences {
    val values: Flow<SettingsValues>
    suspend fun setLanguage(language: Language)
    suspend fun setAddressForm(form: AddressForm)
    suspend fun setTextMode(enabled: Boolean)

    /** Возвращает сохранённую громкость, приведённую к шагу 10 (8.5). */
    suspend fun setVoiceVolume(percent: Int): Int

    /** Возвращает сохранённую скорость, приведённую к диапазону 0,5..2,0 и шагу 0,1 (8.5). */
    suspend fun setVoiceRate(rate: Float): Float
    suspend fun setRetention(period: RetentionPeriod)
    suspend fun setAppLock(enabled: Boolean)

    /** Пустое значение возвращает модель по умолчанию `gpt-4o-mini` (16.10). */
    suspend fun setOpenAiModel(model: String)
    suspend fun setEveningTime(time: LocalTime)
    suspend fun setExactAlarmRationaleShown(shown: Boolean)
}

/** Состояние API_ключа: нет, есть, отклонён OpenAI как недействительный (16.9). */
enum class ApiKeyStatus { ABSENT, PRESENT, INVALID }

/** Что экран знает об API_ключе: только состояние и маска с последними 4 символами (16.3). */
data class ApiKeyView(val status: ApiKeyStatus, val masked: String) {
    companion object {
        val Absent = ApiKeyView(ApiKeyStatus.ABSENT, "")
    }
}

/**
 * API_ключ в `SecretStore` (16.2, 16.3). Наружу отдаётся только [ApiKeyView]; сам ключ экран
 * передаёт в [setApiKey] прямо из поля ввода и нигде не хранит.
 */
interface ApiKeySettings {
    val key: Flow<ApiKeyView>

    /** Сохраняет ключ; пустая строка удаляет ключ. Сбрасывает отметку «недействителен». `false` — не сохранено. */
    suspend fun setApiKey(key: String): Boolean
}

/** Согласия (`ConsentRepository`). Операции возвращают `false`, если сохранить не удалось. */
interface ConsentSettings {
    val state: Flow<ConsentState>

    /** Новое значение сохраняется с датой и временем (1.13). */
    suspend fun setOpenAi(enabled: Boolean): Boolean

    /** Новое значение сохраняется с датой и временем (1.12, 1.13). */
    suspend fun setCuratorNotify(enabled: Boolean): Boolean

    /** Отзыв Информированного_согласия (1.8). */
    suspend fun revoke(): Boolean
}

/** Останавливает Sensor_Service (`ServiceActions.STOP`); `:ui` не зависит от `:sensors` (1.8). */
fun interface SessionStopper {
    fun stop()
}

/**
 * Контакты помощи: Куратор и Доверенное_лицо из `SecretStore`, линия помощи и экстренные службы
 * из Конфигурации_контактов_помощи (18.12). Номера не пишутся в журналы.
 */
interface ContactSettings {
    val contacts: Flow<HelpContacts>

    /** Только [ContactRole.CURATOR] и [ContactRole.TRUSTED_PERSON]; пустое значение удаляет номер. */
    suspend fun setContact(role: ContactRole, number: String?): Boolean
}

/** Разрешение на Точный_будильник (`AlarmManager.canScheduleExactAlarms`, 12.23, 12.24). */
fun interface ExactAlarmAccess {
    fun canScheduleExactAlarms(): Boolean
}

/** Пересчёт плана напоминаний (`ReminderController.replan`) после смены времени или разрешения. */
fun interface ReminderReplanner {
    suspend fun replan()
}

/**
 * Запомненное аудиоустройство для раздела «Аудиоустройства» (конфликт 8, 8.3). Адреса устройства здесь нет;
 * [key] — хеш, на экране он не показывается. [displayName] может быть пустым: тогда экран пишет «Аудиоустройство».
 */
data class AudioDeviceView(val key: DeviceKey, val displayName: String, val answer: DeviceAnswer)

/**
 * Ответы «Это наушники или очки?». `:app` реализует интерфейс поверх `DataStoreAudioDeviceAnswers`
 * (`devices`, `set`, `forget`). Сеттеры бросают исключение, если записать не удалось; прежний ответ сохраняется.
 */
interface AudioDeviceSettings {
    /** Устройства в порядке первого ответа. */
    val devices: Flow<List<AudioDeviceView>>

    suspend fun setAnswer(key: DeviceKey, displayName: String, answer: DeviceAnswer)

    /** «Забыть устройство»: пока ответа нет, устройство не считается Приватным_аудиовыводом. */
    suspend fun forget(key: DeviceKey)
}

/**
 * Удаление данных. Реализует `:app` поверх Session_Store и задачи 20.6 («Удалить все данные»).
 * Возвращает `false`, если удалить не удалось; тогда данные остаются как были.
 */
interface DataEraser {
    /** Удаляет все Записи_сессий после отзыва согласия (1.9). */
    suspend fun deleteAllRecords(): Boolean

    /**
     * Удаляет Записи_сессий, Рекомендации, Журналы_напоминаний, настройки (включая API_ключ, контакты
     * и согласия), ключ шифрования и ключ подписи (15.6). После успеха Companion_App переходит
     * в состояние первого запуска.
     */
    suspend fun deleteAllData(): Boolean
}
