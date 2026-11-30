package app.companion.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.retention.RetentionPeriod
import app.companion.core.speech.VoiceSettings
import java.io.IOException
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Настройки Пользователя (design.md, «Настройки»). API_ключ и номера контактов сюда не входят:
 * они хранятся только в [SecretStore]. Состояние API_ключа (`ApiKeyState`) даёт [SecretStore.apiKeyState].
 */
data class Settings(
    /** Выбранный_язык; null, пока язык не выбран (первый запуск, 19.2). */
    val language: Language? = null,
    val addressForm: AddressForm = DEFAULT_ADDRESS_FORM,
    /** Время_вечернего_диалога, по умолчанию 21:00. */
    val eveningTime: LocalTime = DEFAULT_EVENING_TIME,
    val exactAlarmRationaleShown: Boolean = false,
    /** Текстовый режим вечернего диалога. */
    val textMode: Boolean = false,
    /** Громкость Voice_Output: 0..100, шаг 10 (8.5). */
    val ttsVolumePercent: Int = VoiceSettings.DEFAULT_VOLUME,
    /** Скорость речи: 0,5..2,0, шаг 0,1 (8.5). */
    val ttsRate: Float = VoiceSettings.DEFAULT_RATE,
    /** Срок хранения Записей_сессий; [RetentionPeriod.NONE] — автоматически не удаляются (15.8). */
    val retention: RetentionPeriod = RetentionPeriod.NONE,
    /** Идентификатор модели OpenAI для всех запросов LLM_Client (16.10). */
    val openAiModel: String = DEFAULT_OPENAI_MODEL,
) {
    companion object {
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
        val DEFAULT_EVENING_TIME: LocalTime = LocalTime.of(21, 0)
        val DEFAULT_ADDRESS_FORM = AddressForm.FORMAL
        val Default = Settings()
    }
}

/**
 * Хранение [Settings] в DataStore (Preferences). Значения переживают перезапуск (8.6, 19.4).
 * Громкость и скорость перед записью приводятся к допустимым значениям через [VoiceSettings].
 * Повреждённые или неизвестные значения при чтении заменяются значениями по умолчанию.
 *
 * Сеттеры пробрасывают [IOException], если записать не удалось; прежнее значение при этом сохраняется.
 * Ключи имеют префикс `settings_`, поэтому хранилище можно делить с [ConsentRepository] и [SecretStore].
 */
class SettingsRepository(private val store: DataStore<Preferences>) {

    val settings: Flow<Settings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::read)
        .distinctUntilChanged()

    suspend fun current(): Settings = settings.first()

    suspend fun setLanguage(language: Language?) = edit {
        if (language == null) it.remove(LANGUAGE) else it[LANGUAGE] = language.tag
    }

    suspend fun setAddressForm(form: AddressForm) = edit { it[ADDRESS_FORM] = form.name }

    suspend fun setEveningTime(time: LocalTime) = edit { it[EVENING_MINUTES] = time.hour * 60 + time.minute }

    suspend fun setExactAlarmRationaleShown(shown: Boolean) = edit { it[EXACT_ALARM_RATIONALE] = shown }

    suspend fun setTextMode(enabled: Boolean) = edit { it[TEXT_MODE] = enabled }

    /** Сохраняет громкость, округлённую до допустимого шага; возвращает сохранённое значение. */
    suspend fun setVoiceVolume(percent: Int): Int {
        val value = VoiceSettings.volume(percent)
        edit { it[TTS_VOLUME] = value }
        return value
    }

    /** Сохраняет скорость речи, приведённую к диапазону и шагу; возвращает сохранённое значение. */
    suspend fun setVoiceRate(rate: Float): Float {
        val value = VoiceSettings.rate(rate)
        edit { it[TTS_RATE] = value }
        return value
    }

    suspend fun setRetention(period: RetentionPeriod) = edit { it[RETENTION] = period.name }

    /** Пустое значение возвращает модель по умолчанию. */
    suspend fun setOpenAiModel(model: String) {
        val id = model.trim()
        edit { if (id.isEmpty()) it.remove(OPENAI_MODEL) else it[OPENAI_MODEL] = id }
    }

    /** Удаляет все настройки («Удалить все данные», 15.6). */
    suspend fun clear() = edit { prefs -> ALL_KEYS.forEach { prefs.remove(it) } }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.edit { block(it) }
    }

    private fun read(p: Preferences): Settings = Settings(
        language = p[LANGUAGE]?.trim()?.takeIf { it.isNotEmpty() }?.let(::Language),
        addressForm = p[ADDRESS_FORM]?.let { name -> AddressForm.entries.firstOrNull { it.name == name } }
            ?: Settings.DEFAULT_ADDRESS_FORM,
        eveningTime = p[EVENING_MINUTES]?.takeIf { it in 0 until MINUTES_PER_DAY }
            ?.let { LocalTime.of(it / 60, it % 60) }
            ?: Settings.DEFAULT_EVENING_TIME,
        exactAlarmRationaleShown = p[EXACT_ALARM_RATIONALE] ?: false,
        textMode = p[TEXT_MODE] ?: false,
        ttsVolumePercent = p[TTS_VOLUME]?.let(VoiceSettings::volume) ?: VoiceSettings.DEFAULT_VOLUME,
        ttsRate = p[TTS_RATE]?.let(VoiceSettings::rate) ?: VoiceSettings.DEFAULT_RATE,
        retention = p[RETENTION]?.let { name -> RetentionPeriod.entries.firstOrNull { it.name == name } }
            ?: RetentionPeriod.NONE,
        openAiModel = p[OPENAI_MODEL]?.trim()?.takeIf { it.isNotEmpty() } ?: Settings.DEFAULT_OPENAI_MODEL,
    )

    private companion object {
        const val MINUTES_PER_DAY = 24 * 60
        val LANGUAGE = stringPreferencesKey("settings_language")
        val ADDRESS_FORM = stringPreferencesKey("settings_address_form")
        val EVENING_MINUTES = intPreferencesKey("settings_evening_minutes")
        val EXACT_ALARM_RATIONALE = booleanPreferencesKey("settings_exact_alarm_rationale_shown")
        val TEXT_MODE = booleanPreferencesKey("settings_text_mode")
        val TTS_VOLUME = intPreferencesKey("settings_tts_volume")
        val TTS_RATE = floatPreferencesKey("settings_tts_rate")
        val RETENTION = stringPreferencesKey("settings_retention")
        val OPENAI_MODEL = stringPreferencesKey("settings_openai_model")

        /**
         * Ключ бывшего переключателя защиты входа (задача 26.7). Защиты входа в этой версии нет (Д12, ОД7):
         * значение не читается и ни на что не влияет, ключ нужен только чтобы [clear] удалял его из старых файлов.
         */
        val LEGACY_APP_LOCK = booleanPreferencesKey("settings_app_lock")
        val ALL_KEYS: List<Preferences.Key<*>> = listOf(
            LANGUAGE, ADDRESS_FORM, EVENING_MINUTES, EXACT_ALARM_RATIONALE, TEXT_MODE,
            TTS_VOLUME, TTS_RATE, RETENTION, OPENAI_MODEL, LEGACY_APP_LOCK,
        )
    }
}
