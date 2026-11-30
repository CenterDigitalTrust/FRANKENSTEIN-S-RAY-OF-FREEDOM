package app.companion.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.consent.ConsentPolicy
import app.companion.core.consent.ConsentState
import app.companion.core.escalation.ContactNotice
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.EscalationPolicy
import app.companion.core.escalation.HelpContacts
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.LlmMode
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.retention.RetentionPeriod
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.time.Clock
import app.companion.ui.consent.ConsentText
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Сообщения экрана настроек. Тексты локализует экран. */
enum class SettingsNotice {
    /** Настройки не удалось прочитать. */
    LOAD_FAILED,

    /** Значение не сохранено; действует прежнее. */
    SAVE_FAILED,
    KEY_SAVED,
    KEY_REMOVED,
    KEY_SAVE_FAILED,
    MODEL_SAVED,
    CONTACT_SAVED,
    CONSENT_SAVE_FAILED,

    /** Отзыв не сохранён; Sensor_Service при этом уже остановлен. */
    REVOKE_FAILED,

    /** Подтверждение удаления Записей_сессий после отзыва (1.9). */
    RECORDS_DELETED,
    RECORDS_DELETE_FAILED,
    DELETE_ALL_FAILED,

    /** Устройство забыто: при следующем подключении вопрос «Это наушники или очки?» задаётся снова (8.3). */
    DEVICE_FORGOTTEN,
}

/** Шаги отзыва Информированного_согласия (1.8, 1.9). */
enum class RevokeStep {
    /** Подтвердить отзыв. */
    CONFIRM,

    /** Согласие отозвано, сессия остановлена: удалить Записи_сессий или сохранить их. */
    CHOOSE_RECORDS,
}

data class SettingsUiState(
    val loading: Boolean = true,
    /** Только языки с полным набором ресурсов (19.5). */
    val availableLanguages: List<Language> = emptyList(),
    val values: SettingsValues = SettingsValues.Default,
    val apiKey: ApiKeyView = ApiKeyView.Absent,
    /** Статус «базовый режим» или работа с OpenAI (16.4, 16.9). */
    val llmStatus: LlmMode = LlmMode.BaseMode(BaseModeReason.NO_KEY),
    val consent: ConsentState = ConsentState.Initial,
    /** Информированное_согласие получено, не отозвано и дано для текущей версии текста. */
    val consentValid: Boolean = false,
    /** Канал уведомления Куратора реализован (`CuratorNotifier.available`, О2). */
    val curatorChannelAvailable: Boolean = false,
    val contacts: HelpContacts = HelpContacts.NONE,
    /** Предупреждения о номерах помощи (18.12, 18.13). */
    val contactNotices: Set<ContactNotice> = emptySet(),
    /** Раздел «Аудиоустройства»: устройства с ответом «Это наушники или очки?» (конфликт 8, 8.3). */
    val audioDevices: List<AudioDeviceView> = emptyList(),
    /** Разрешение на Точный_будильник выдано; иначе предупреждение о неточном будильнике (12.24). */
    val exactAlarmAllowed: Boolean = true,
    /** Открыт диалог с перечнем данных для Куратора перед включением согласия (1.12). */
    val curatorDialog: Boolean = false,
    val revokeStep: RevokeStep? = null,
    val deleteAllDialog: Boolean = false,
    /** Идёт сохранение API_ключа. */
    val keyBusy: Boolean = false,
    /** Идёт удаление данных. */
    val erasing: Boolean = false,
    val notices: List<SettingsNotice> = emptyList(),
) {
    /** Форма обращения «ты»/«вы» есть только для украинского и русского (11.4). */
    val addressFormAvailable: Boolean get() = values.language in ADDRESS_FORM_LANGUAGES

    /** Переключатель Согласия_на_уведомление_куратора неактивен, пока канал не настроен (О2). */
    val curatorToggleEnabled: Boolean get() = curatorChannelAvailable

    /** Подтвердить включение можно только при заданном номере Куратора: иначе уведомлять некого. */
    val curatorConfirmEnabled: Boolean
        get() = curatorChannelAvailable && contacts.isConfigured(ContactRole.CURATOR)

    companion object {
        val ADDRESS_FORM_LANGUAGES: Set<Language> = setOf(Language.UK, Language.RU)
    }
}

/** Статус для настроек: чего не хватает для работы с OpenAI (16.4, 16.9). */
object LlmStatusResolver {
    /**
     * Нет ключа, ключ недействителен или Согласие_на_OpenAI выключено — Базовый_режим с этой причиной
     * по данным настроек. Иначе — текущий режим клиента ([clientMode]: сеть, ошибки ответа).
     */
    fun resolve(key: ApiKeyStatus, openAiConsent: Boolean, clientMode: LlmMode): LlmMode = when {
        key == ApiKeyStatus.ABSENT -> LlmMode.BaseMode(BaseModeReason.NO_KEY)
        key == ApiKeyStatus.INVALID -> LlmMode.BaseMode(BaseModeReason.KEY_INVALID)
        !openAiConsent -> LlmMode.BaseMode(BaseModeReason.NO_CONSENT)
        else -> clientMode
    }
}

/**
 * Экран настроек. Зависимости — узкие интерфейсы из `SettingsGateways.kt`; Hilt подключает `:app` (27.1).
 *
 * API_ключ не попадает в [state]: экран передаёт его в [onSaveApiKey] прямо из поля ввода, а наружу
 * виден только [ApiKeyView] с маской (16.3). Номера Куратора и Доверенного_лица в [state] есть,
 * потому что Пользователь видит и редактирует их на этом экране; в журналы они не пишутся.
 *
 * [llmMode] — `LlmClient.mode`; `:app` пересчитывает его при смене ключа, согласия и сети.
 */
class SettingsViewModel(
    availableLanguages: List<Language>,
    private val preferences: SettingsPreferences,
    private val apiKeys: ApiKeySettings,
    private val consents: ConsentSettings,
    private val contacts: ContactSettings,
    private val sessionStopper: SessionStopper,
    private val exactAlarms: ExactAlarmAccess,
    private val reminders: ReminderReplanner,
    private val eraser: DataEraser,
    private val audioDevices: AudioDeviceSettings,
    llmMode: Flow<LlmMode>,
    curatorChannelAvailable: Boolean,
    private val clock: Clock = Clock.System,
    private val escalationPolicy: EscalationPolicy = EscalationPolicy(),
    private val consentTextVersion: String = ConsentText.VERSION,
) : ViewModel() {

    private val _state = MutableStateFlow(
        SettingsUiState(
            availableLanguages = availableLanguages,
            curatorChannelAvailable = curatorChannelAvailable,
            exactAlarmAllowed = safeCanScheduleExact(),
        ),
    )
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private var clientMode: LlmMode = LlmMode.BaseMode(BaseModeReason.NO_KEY)

    init {
        collect(preferences.values) { s, v -> s.copy(values = v, loading = false) }
        collect(apiKeys.key) { s, key -> s.copy(apiKey = key) }
        collect(consents.state) { s, c ->
            s.copy(consent = c, consentValid = ConsentPolicy.isValid(c, consentTextVersion))
        }
        collect(contacts.contacts) { s, c ->
            s.copy(contacts = c, contactNotices = escalationPolicy.notices(c, today()))
        }
        collect(audioDevices.devices) { s, d -> s.copy(audioDevices = d) }
        collect(llmMode) { s, mode ->
            clientMode = mode
            s
        }
    }

    // --- Язык, форма обращения, голос, текстовый режим (19.4, 11.4, 8.5, 8.6) ---

    /**
     * Сохраняет Выбранный_язык и вызывает [onApplied], чтобы интерфейс сразу перешёл на новый язык (19.4).
     * Активная_сессия не завершается: подсказки и распознавание берут язык из настроек при следующем запуске.
     */
    fun onSelectLanguage(language: Language, onApplied: (Language) -> Unit) {
        if (language !in _state.value.availableLanguages || language == _state.value.values.language) return
        viewModelScope.launch {
            if (save { preferences.setLanguage(language) }) onApplied(language)
        }
    }

    fun onAddressFormChange(form: AddressForm) = launchSave { preferences.setAddressForm(form) }

    fun onTextModeChange(enabled: Boolean) = launchSave { preferences.setTextMode(enabled) }

    fun onVolumeChange(percent: Int) = launchSave { preferences.setVoiceVolume(percent) }

    fun onRateChange(rate: Float) = launchSave { preferences.setVoiceRate(rate) }

    // --- Хранение и защита входа (15.3, 15.8) ---

    fun onRetentionChange(period: RetentionPeriod) = launchSave { preferences.setRetention(period) }

    fun onAppLockChange(enabled: Boolean) = launchSave { preferences.setAppLock(enabled) }

    // --- API_ключ и модель (16.2, 16.3, 16.9, 16.10) ---

    /** Сохраняет ключ из поля ввода. Значение не копируется в [state] и не пишется в журналы. */
    fun onSaveApiKey(key: String) {
        if (key.isBlank() || _state.value.keyBusy) return
        updateKey { apiKeys.setApiKey(key) to SettingsNotice.KEY_SAVED }
    }

    fun onRemoveApiKey() {
        if (_state.value.apiKey.status == ApiKeyStatus.ABSENT || _state.value.keyBusy) return
        updateKey { apiKeys.setApiKey("") to SettingsNotice.KEY_REMOVED }
    }

    /** Пустое значение возвращает модель по умолчанию `gpt-4o-mini`. */
    fun onSaveModel(model: String) {
        viewModelScope.launch {
            if (save { preferences.setOpenAiModel(model.trim()) }) addNotice(SettingsNotice.MODEL_SAVED)
        }
    }

    // --- Согласия (1.11, 1.12, 1.13) ---

    fun onOpenAiConsentChange(enabled: Boolean) {
        viewModelScope.launch { saveConsent { consents.setOpenAi(enabled) } }
    }

    /**
     * Включение Согласия_на_уведомление_куратора открывает перечень данных для Куратора и его контакт;
     * согласие сохраняется только после [onConfirmCuratorNotify] (1.12). Выключение сохраняется сразу.
     * Пока канал не настроен, переключатель не действует (О2).
     */
    fun onCuratorNotifyChange(enabled: Boolean) {
        if (!_state.value.curatorToggleEnabled) return
        if (enabled) {
            _state.update { it.copy(curatorDialog = true) }
        } else {
            viewModelScope.launch { saveConsent { consents.setCuratorNotify(false) } }
        }
    }

    fun onConfirmCuratorNotify() {
        if (!_state.value.curatorDialog || !_state.value.curatorConfirmEnabled) return
        _state.update { it.copy(curatorDialog = false) }
        viewModelScope.launch { saveConsent { consents.setCuratorNotify(true) } }
    }

    /** Отмена в диалоге: согласие остаётся выключенным. */
    fun onCancelCuratorNotify() = _state.update { it.copy(curatorDialog = false) }

    // --- Отзыв Информированного_согласия (1.8, 1.9) ---

    fun onRequestRevoke() {
        if (!_state.value.consentValid) return
        _state.update { it.copy(revokeStep = RevokeStep.CONFIRM) }
    }

    fun onCancelRevoke() {
        if (_state.value.revokeStep == RevokeStep.CONFIRM) _state.update { it.copy(revokeStep = null) }
    }

    /** Сначала останавливает Sensor_Service (не позже 1 с, 1.8), затем сохраняет отзыв и предлагает выбор. */
    fun onConfirmRevoke() {
        if (_state.value.revokeStep != RevokeStep.CONFIRM) return
        attemptSync { sessionStopper.stop() }
        _state.update { it.copy(revokeStep = RevokeStep.CHOOSE_RECORDS) }
        viewModelScope.launch {
            if (!saveConsent(SettingsNotice.REVOKE_FAILED) { consents.revoke() }) {
                _state.update { it.copy(revokeStep = null) }
            }
        }
    }

    /** «Сохранить записи» или закрытие окна без выбора: записи остаются без изменений (1.9). */
    fun onKeepRecords() {
        if (_state.value.revokeStep == RevokeStep.CHOOSE_RECORDS) _state.update { it.copy(revokeStep = null) }
    }

    fun onDeleteRecordsAfterRevoke() {
        if (_state.value.revokeStep != RevokeStep.CHOOSE_RECORDS || _state.value.erasing) return
        _state.update { it.copy(revokeStep = null, erasing = true) }
        viewModelScope.launch {
            val ok = attemptBoolean { eraser.deleteAllRecords() }
            _state.update { it.copy(erasing = false) }
            addNotice(if (ok) SettingsNotice.RECORDS_DELETED else SettingsNotice.RECORDS_DELETE_FAILED)
        }
    }

    // --- Контакты (18.11, 18.12, 18.13) ---

    /** Номер Куратора или Доверенного_лица; пустое значение удаляет номер. */
    fun onSaveContact(role: ContactRole, number: String) {
        if (role != ContactRole.CURATOR && role != ContactRole.TRUSTED_PERSON) return
        viewModelScope.launch {
            val ok = attemptBoolean { contacts.setContact(role, number.trim().ifEmpty { null }) }
            addNotice(if (ok) SettingsNotice.CONTACT_SAVED else SettingsNotice.SAVE_FAILED)
        }
    }

    // --- Аудиоустройства (8.3, конфликт 8) ---

    /**
     * Меняет ответ «Наушники или очки / Колонка или другое» для запомненного устройства. Имя для показа
     * сохраняется прежним. Новый ответ сразу действует для маршрута Подсказок: `AudioDeviceAnswers.answers`.
     */
    fun onDeviceAnswerChange(key: DeviceKey, answer: DeviceAnswer) {
        val device = _state.value.audioDevices.firstOrNull { it.key == key } ?: return
        if (device.answer == answer) return
        launchSave { audioDevices.setAnswer(key, device.displayName, answer) }
    }

    /** «Забыть устройство»: пока нового ответа нет, Подсказки для него приходят Тихим_уведомлением_подсказки. */
    fun onForgetDevice(key: DeviceKey) {
        if (_state.value.audioDevices.none { it.key == key }) return
        viewModelScope.launch {
            if (save { audioDevices.forget(key) }) addNotice(SettingsNotice.DEVICE_FORGOTTEN)
        }
    }

    // --- Время напоминания и точный будильник (12.1, 12.23, 12.24) ---

    /**
     * Сохраняет Время_вечернего_диалога и пересчитывает план. При первой настройке без разрешения
     * на Точный_будильник вызывает [onNeedExactAlarmRationale] один раз (12.23).
     */
    fun onEveningTimeChange(time: LocalTime, onNeedExactAlarmRationale: () -> Unit) {
        viewModelScope.launch {
            if (!save { preferences.setEveningTime(time) }) return@launch
            attempt { reminders.replan() }
            val allowed = safeCanScheduleExact()
            _state.update { it.copy(exactAlarmAllowed = allowed) }
            if (!allowed && !_state.value.values.exactAlarmRationaleShown) {
                if (save { preferences.setExactAlarmRationaleShown(true) }) onNeedExactAlarmRationale()
            }
        }
    }

    /** Повторная проверка разрешения при возврате на экран; при смене разрешения план пересчитывается. */
    fun onResumed() {
        val allowed = safeCanScheduleExact()
        val changed = allowed != _state.value.exactAlarmAllowed
        _state.update {
            it.copy(exactAlarmAllowed = allowed, contactNotices = escalationPolicy.notices(it.contacts, today()))
        }
        if (changed) viewModelScope.launch { attempt { reminders.replan() } }
    }

    // --- «Удалить все данные» (15.6) ---

    fun onRequestDeleteAll() = _state.update { it.copy(deleteAllDialog = true) }

    /** Отмена: все данные остаются без изменений. */
    fun onCancelDeleteAll() = _state.update { it.copy(deleteAllDialog = false) }

    /**
     * Останавливает Sensor_Service, удаляет все данные и вызывает [onDeleted], чтобы приложение
     * перешло в состояние первого запуска. При ошибке показывает сообщение.
     */
    fun onConfirmDeleteAll(onDeleted: () -> Unit) {
        if (!_state.value.deleteAllDialog || _state.value.erasing) return
        _state.update { it.copy(deleteAllDialog = false, erasing = true) }
        attemptSync { sessionStopper.stop() }
        viewModelScope.launch {
            val ok = attemptBoolean { eraser.deleteAllData() }
            _state.update { it.copy(erasing = false) }
            if (ok) onDeleted() else addNotice(SettingsNotice.DELETE_ALL_FAILED)
        }
    }

    fun onDismissNotice(notice: SettingsNotice) = _state.update { it.copy(notices = it.notices - notice) }

    // --- Внутреннее ---

    private fun <T> collect(flow: Flow<T>, reduce: (SettingsUiState, T) -> SettingsUiState) {
        viewModelScope.launch {
            flow.catch { e ->
                if (e is CancellationException) throw e
                _state.update { it.copy(loading = false) }
                addNotice(SettingsNotice.LOAD_FAILED)
            }.collect { value ->
                _state.update { s -> withStatus(reduce(s, value)) }
            }
        }
    }

    private fun withStatus(s: SettingsUiState): SettingsUiState =
        s.copy(llmStatus = LlmStatusResolver.resolve(s.apiKey.status, s.consent.openAi.enabled, clientMode))

    private fun updateKey(block: suspend () -> Pair<Boolean, SettingsNotice>) {
        _state.update { it.copy(keyBusy = true) }
        viewModelScope.launch {
            var notice = SettingsNotice.KEY_SAVE_FAILED
            attempt {
                val (ok, success) = block()
                if (ok) notice = success
            }
            _state.update { it.copy(keyBusy = false) }
            addNotice(notice)
        }
    }

    private fun launchSave(block: suspend () -> Unit) {
        viewModelScope.launch { save(block) }
    }

    /** Сохраняет значение; при ошибке показывает [SettingsNotice.SAVE_FAILED]. */
    private suspend fun save(block: suspend () -> Unit): Boolean {
        val ok = attempt(block)
        if (ok) _state.update { it.copy(notices = it.notices - SettingsNotice.SAVE_FAILED) }
        else addNotice(SettingsNotice.SAVE_FAILED)
        return ok
    }

    private suspend fun saveConsent(
        failure: SettingsNotice = SettingsNotice.CONSENT_SAVE_FAILED,
        block: suspend () -> Boolean,
    ): Boolean {
        val ok = attemptBoolean(block)
        if (!ok) addNotice(failure)
        return ok
    }

    private fun addNotice(notice: SettingsNotice) =
        _state.update { if (notice in it.notices) it else it.copy(notices = it.notices + notice) }

    private fun today(): LocalDate = clock.now().atZone(clock.zone()).toLocalDate()

    private fun safeCanScheduleExact(): Boolean = try {
        exactAlarms.canScheduleExactAlarms()
    } catch (e: Exception) {
        false
    }
}

private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

private suspend fun attemptBoolean(block: suspend () -> Boolean): Boolean {
    var result = false
    return attempt { result = block() } && result
}

private inline fun attemptSync(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        // Остановка сессии не должна мешать отзыву согласия или удалению данных.
    }
}
