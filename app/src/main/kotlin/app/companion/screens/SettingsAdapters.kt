package app.companion.screens

import app.companion.core.consent.ConsentState
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.HelpContacts
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.retention.RetentionPeriod
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.data.erase.AllDataEraser
import app.companion.data.settings.ApiKeyState
import app.companion.data.settings.AudioDeviceEntry
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.DataStoreAudioDeviceAnswers
import app.companion.data.settings.SecretStore
import app.companion.data.settings.Settings
import app.companion.data.settings.SettingsRepository
import app.companion.state.AppState
import app.companion.ui.settings.ApiKeySettings
import app.companion.ui.settings.ApiKeyStatus
import app.companion.ui.settings.ApiKeyView
import app.companion.ui.settings.AudioDeviceSettings
import app.companion.ui.settings.AudioDeviceView
import app.companion.ui.settings.ConsentSettings
import app.companion.ui.settings.ContactSettings
import app.companion.ui.settings.DataEraser
import app.companion.ui.settings.SettingsPreferences
import app.companion.ui.settings.SettingsValues
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Настройки `:data` в виде, который видит экран (`SettingsValues` повторяет `Settings`). */
fun Settings.toValues(): SettingsValues = SettingsValues(
    language = language,
    addressForm = addressForm,
    eveningTime = eveningTime,
    exactAlarmRationaleShown = exactAlarmRationaleShown,
    textMode = textMode,
    ttsVolumePercent = ttsVolumePercent,
    ttsRate = ttsRate,
    retention = retention,
    openAiModel = openAiModel,
)

fun ApiKeyState.toStatus(): ApiKeyStatus = when (this) {
    ApiKeyState.ABSENT -> ApiKeyStatus.ABSENT
    ApiKeyState.PRESENT -> ApiKeyStatus.PRESENT
    ApiKeyState.INVALID -> ApiKeyStatus.INVALID
}

fun AudioDeviceEntry.toView(): AudioDeviceView = AudioDeviceView(key, displayName, answer)

class RepositoryPreferences(private val repository: SettingsRepository) : SettingsPreferences {
    override val values: Flow<SettingsValues> = repository.settings.map { it.toValues() }
    override suspend fun setLanguage(language: Language) = repository.setLanguage(language)
    override suspend fun setAddressForm(form: AddressForm) = repository.setAddressForm(form)
    override suspend fun setTextMode(enabled: Boolean) = repository.setTextMode(enabled)
    override suspend fun setVoiceVolume(percent: Int): Int = repository.setVoiceVolume(percent)
    override suspend fun setVoiceRate(rate: Float): Float = repository.setVoiceRate(rate)
    override suspend fun setRetention(period: RetentionPeriod) = repository.setRetention(period)
    override suspend fun setOpenAiModel(model: String) = repository.setOpenAiModel(model)
    override suspend fun setEveningTime(time: LocalTime) = repository.setEveningTime(time)
    override suspend fun setExactAlarmRationaleShown(shown: Boolean) = repository.setExactAlarmRationaleShown(shown)
}

/**
 * API_ключ (16.2, 16.3): экран получает только состояние и маску с последними 4 символами. Новый ключ
 * сразу перечитывается для LLM_Client. Значение ключа нигде не журналируется.
 */
class SecretApiKeySettings(private val secrets: SecretStore, private val state: AppState) : ApiKeySettings {
    override val key: Flow<ApiKeyView> =
        combine(secrets.apiKeyState, secrets.maskedApiKey) { status, masked -> ApiKeyView(status.toStatus(), masked) }

    override suspend fun setApiKey(key: String): Boolean {
        val saved = secrets.setApiKey(key)
        state.reloadApiKey()
        return saved
    }
}

class RepositoryConsentSettings(private val repository: ConsentRepository) : ConsentSettings {
    override val state: Flow<ConsentState> = repository.state
    override suspend fun setOpenAi(enabled: Boolean): Boolean = repository.setOpenAi(enabled)
    override suspend fun setCuratorNotify(enabled: Boolean): Boolean = repository.setCuratorNotify(enabled)
    override suspend fun revoke(): Boolean = repository.revoke()
}

/** Куратор и Доверенное_лицо — в `SecretStore`; линия помощи и экстренные службы — из конфигурации (18.12). */
class SecretContactSettings(private val secrets: SecretStore, private val state: AppState) : ContactSettings {
    override val contacts: Flow<HelpContacts> = state.contacts
    override suspend fun setContact(role: ContactRole, number: String?): Boolean = secrets.setContact(role, number)
}

class StoredAudioDeviceSettings(private val answers: DataStoreAudioDeviceAnswers) : AudioDeviceSettings {
    override val devices: Flow<List<AudioDeviceView>> = answers.devices.map { map -> map.values.map { it.toView() } }
    override suspend fun setAnswer(key: DeviceKey, displayName: String, answer: DeviceAnswer) =
        answers.set(key, displayName, answer)
    override suspend fun forget(key: DeviceKey) = answers.forget(key)
}

/**
 * «Удалить все данные» (15.6) и удаление записей после отзыва согласия (1.9) через [AllDataEraser].
 * После полного удаления отменяются напоминания ([afterAllDataDeleted]) и сбрасывается ключ в памяти.
 */
class AppDataEraser(
    private val eraser: AllDataEraser,
    private val state: AppState,
    private val onRecordsChanged: () -> Unit,
    private val afterAllDataDeleted: suspend () -> Unit,
) : DataEraser {
    override suspend fun deleteAllRecords(): Boolean = eraser.deleteAllRecords().also { onRecordsChanged() }

    override suspend fun deleteAllData(): Boolean {
        val deleted = eraser.deleteAllData()
        if (deleted) afterAllDataDeleted()
        state.reloadApiKey()
        onRecordsChanged()
        return deleted
    }
}
