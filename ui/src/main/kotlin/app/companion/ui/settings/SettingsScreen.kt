package app.companion.ui.settings

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.core.escalation.ContactNotice
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.VerifiedNumber
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.LlmMode
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.retention.RetentionPeriod
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.VoiceSettings
import app.companion.ui.R
import app.companion.ui.audio.audioDeviceName
import app.companion.ui.language.languageName
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Действия экрана настроек; [SettingsScreen] связывает их с [SettingsViewModel]. */
class SettingsActions(
    val onSelectLanguage: (Language) -> Unit,
    val onAddressFormChange: (AddressForm) -> Unit,
    val onVolumeChange: (Int) -> Unit,
    val onRateChange: (Float) -> Unit,
    val onTextModeChange: (Boolean) -> Unit,
    val onEveningTimeChange: (LocalTime) -> Unit,
    val onOpenExactAlarmRationale: () -> Unit,
    val onRetentionChange: (RetentionPeriod) -> Unit,
    val onSaveApiKey: (String) -> Unit,
    val onRemoveApiKey: () -> Unit,
    val onSaveModel: (String) -> Unit,
    val onOpenAiConsentChange: (Boolean) -> Unit,
    val onCuratorNotifyChange: (Boolean) -> Unit,
    val onConfirmCuratorNotify: () -> Unit,
    val onCancelCuratorNotify: () -> Unit,
    val onOpenConsent: () -> Unit,
    val onOpenPrivacy: () -> Unit,
    val onRequestRevoke: () -> Unit,
    val onConfirmRevoke: () -> Unit,
    val onCancelRevoke: () -> Unit,
    val onDeleteRecordsAfterRevoke: () -> Unit,
    val onKeepRecords: () -> Unit,
    val onSaveContact: (ContactRole, String) -> Unit,
    val onDeviceAnswerChange: (DeviceKey, DeviceAnswer) -> Unit,
    val onForgetDevice: (DeviceKey) -> Unit,
    val onRequestDeleteAll: () -> Unit,
    val onConfirmDeleteAll: () -> Unit,
    val onCancelDeleteAll: () -> Unit,
    val onDismissNotice: (SettingsNotice) -> Unit,
    val onBack: () -> Unit,
)

/**
 * Экран настроек. [onLanguageApplied] сразу переключает язык интерфейса (19.4).
 * [onOpenExactAlarmRationale] открывает `ExactAlarmRationaleScreen` (12.23), [onOpenConsent] — экран согласия,
 * [onOpenPrivacy] — Экран_политики (25.4), [onAllDataDeleted] переводит Companion_App в состояние первого запуска (15.6).
 * При каждом показе экрана заново проверяются разрешение на Точный_будильник и даты проверки номеров.
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onLanguageApplied: (Language) -> Unit,
    onOpenExactAlarmRationale: () -> Unit,
    onOpenConsent: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onAllDataDeleted: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResumed() }
    val languageApplied by rememberUpdatedState(onLanguageApplied)
    val openRationale by rememberUpdatedState(onOpenExactAlarmRationale)
    val openConsent by rememberUpdatedState(onOpenConsent)
    val openPrivacy by rememberUpdatedState(onOpenPrivacy)
    val deleted by rememberUpdatedState(onAllDataDeleted)
    val back by rememberUpdatedState(onBack)
    val actions = remember(viewModel) {
        SettingsActions(
            onSelectLanguage = { language -> viewModel.onSelectLanguage(language) { languageApplied(it) } },
            onAddressFormChange = viewModel::onAddressFormChange,
            onVolumeChange = viewModel::onVolumeChange,
            onRateChange = viewModel::onRateChange,
            onTextModeChange = viewModel::onTextModeChange,
            onEveningTimeChange = { time -> viewModel.onEveningTimeChange(time) { openRationale() } },
            onOpenExactAlarmRationale = { openRationale() },
            onRetentionChange = viewModel::onRetentionChange,
            onSaveApiKey = viewModel::onSaveApiKey,
            onRemoveApiKey = viewModel::onRemoveApiKey,
            onSaveModel = viewModel::onSaveModel,
            onOpenAiConsentChange = viewModel::onOpenAiConsentChange,
            onCuratorNotifyChange = viewModel::onCuratorNotifyChange,
            onConfirmCuratorNotify = viewModel::onConfirmCuratorNotify,
            onCancelCuratorNotify = viewModel::onCancelCuratorNotify,
            onOpenConsent = { openConsent() },
            onOpenPrivacy = { openPrivacy() },
            onRequestRevoke = viewModel::onRequestRevoke,
            onConfirmRevoke = viewModel::onConfirmRevoke,
            onCancelRevoke = viewModel::onCancelRevoke,
            onDeleteRecordsAfterRevoke = viewModel::onDeleteRecordsAfterRevoke,
            onKeepRecords = viewModel::onKeepRecords,
            onSaveContact = viewModel::onSaveContact,
            onDeviceAnswerChange = viewModel::onDeviceAnswerChange,
            onForgetDevice = viewModel::onForgetDevice,
            onRequestDeleteAll = viewModel::onRequestDeleteAll,
            onConfirmDeleteAll = { viewModel.onConfirmDeleteAll { deleted() } },
            onCancelDeleteAll = viewModel::onCancelDeleteAll,
            onDismissNotice = viewModel::onDismissNotice,
            onBack = { back() },
        )
    }
    SettingsContent(state, actions)
}

@Composable
fun SettingsContent(state: SettingsUiState, actions: SettingsActions) {
    val snackbar = remember { SnackbarHostState() }
    val notice = state.notices.firstOrNull()
    val noticeMessage = notice?.let { stringResource(noticeText(it)) }
    val dismissLabel = stringResource(R.string.settings_dismiss)
    LaunchedEffect(notice) {
        if (notice != null && noticeMessage != null) {
            snackbar.showSnackbar(noticeMessage, actionLabel = dismissLabel, duration = SnackbarDuration.Long)
            actions.onDismissNotice(notice)
        }
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.screen_settings),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            if (state.loading) {
                Text(stringResource(R.string.settings_loading), style = MaterialTheme.typography.bodyLarge)
            } else {
                LanguageSection(state, actions)
                VoiceSection(state, actions)
                AudioDevicesSection(state, actions)
                ReminderSection(state, actions)
                OpenAiSection(state, actions)
                ConsentSection(state, actions)
                ContactsSection(state, actions)
                DataSection(state, actions)
            }
            HorizontalDivider()
            OutlinedButton(onClick = actions.onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_back_home))
            }
        }
    }
    SettingsDialogs(state, actions)
}

// --- Разделы ---

@Composable
private fun LanguageSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_language)
    Column(Modifier.selectableGroup()) {
        state.availableLanguages.forEach { language ->
            RadioRow(
                label = languageName(language),
                selected = language == state.values.language,
                onClick = { actions.onSelectLanguage(language) },
            )
        }
    }
    if (state.addressFormAvailable) {
        Text(stringResource(R.string.settings_address_title), style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup()) {
            RadioRow(
                label = stringResource(R.string.settings_address_informal),
                selected = state.values.addressForm == AddressForm.INFORMAL,
                onClick = { actions.onAddressFormChange(AddressForm.INFORMAL) },
            )
            RadioRow(
                label = stringResource(R.string.settings_address_formal),
                selected = state.values.addressForm == AddressForm.FORMAL,
                onClick = { actions.onAddressFormChange(AddressForm.FORMAL) },
            )
        }
    }
}

@Composable
private fun VoiceSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_voice)
    // Слайдер двигается локально, значение сохраняется при отпускании (8.5, 8.6).
    var volume by remember(state.values.ttsVolumePercent) {
        mutableFloatStateOf(state.values.ttsVolumePercent.toFloat())
    }
    val volumeLabel = stringResource(R.string.settings_volume, VoiceSettings.volume(volume.roundToInt()))
    Text(volumeLabel, style = MaterialTheme.typography.bodyLarge)
    Slider(
        value = volume,
        onValueChange = { volume = it },
        onValueChangeFinished = { actions.onVolumeChange(VoiceSettings.volume(volume.roundToInt())) },
        valueRange = VoiceSettings.MIN_VOLUME.toFloat()..VoiceSettings.MAX_VOLUME.toFloat(),
        steps = (VoiceSettings.MAX_VOLUME - VoiceSettings.MIN_VOLUME) / VoiceSettings.VOLUME_STEP - 1,
        modifier = Modifier.semantics { contentDescription = volumeLabel },
    )
    var rate by remember(state.values.ttsRate) { mutableFloatStateOf(state.values.ttsRate) }
    val rateLabel = stringResource(R.string.settings_rate, String.format(currentLocale(), "%.1f", VoiceSettings.rate(rate)))
    Text(rateLabel, style = MaterialTheme.typography.bodyLarge)
    Slider(
        value = rate,
        onValueChange = { rate = it },
        onValueChangeFinished = { actions.onRateChange(VoiceSettings.rate(rate)) },
        valueRange = VoiceSettings.MIN_RATE..VoiceSettings.MAX_RATE,
        steps = ((VoiceSettings.MAX_RATE - VoiceSettings.MIN_RATE) / VoiceSettings.RATE_STEP).roundToInt() - 1,
        modifier = Modifier.semantics { contentDescription = rateLabel },
    )
    SwitchRow(
        title = stringResource(R.string.settings_text_mode),
        description = stringResource(R.string.settings_text_mode_desc),
        checked = state.values.textMode,
        onChange = actions.onTextModeChange,
    )
}

/** «Аудиоустройства»: имя для показа и ответ; адрес и ключ устройства не показываются (конфликт 8, 8.3). */
@Composable
private fun AudioDevicesSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_audio_devices)
    Text(stringResource(R.string.settings_audio_devices_info), style = MaterialTheme.typography.bodySmall)
    if (state.audioDevices.isEmpty()) {
        Text(stringResource(R.string.settings_audio_devices_empty), style = MaterialTheme.typography.bodyMedium)
        return
    }
    state.audioDevices.forEach { device ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(audioDeviceName(device.displayName), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    RadioRow(
                        label = stringResource(R.string.audio_kind_private),
                        selected = device.answer == DeviceAnswer.PRIVATE,
                        onClick = { actions.onDeviceAnswerChange(device.key, DeviceAnswer.PRIVATE) },
                    )
                    RadioRow(
                        label = stringResource(R.string.audio_kind_not_private),
                        selected = device.answer == DeviceAnswer.NOT_PRIVATE,
                        onClick = { actions.onDeviceAnswerChange(device.key, DeviceAnswer.NOT_PRIVATE) },
                    )
                }
                TextButton(onClick = { actions.onForgetDevice(device.key) }) {
                    Text(stringResource(R.string.settings_audio_forget))
                }
            }
        }
    }
}

@Composable
private fun ReminderSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_reminder)
    var picking by remember { mutableStateOf(false) }
    val time = state.values.eveningTime
    Text(
        stringResource(R.string.settings_evening_time, String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)),
        style = MaterialTheme.typography.bodyLarge,
    )
    OutlinedButton(onClick = { picking = true }) { Text(stringResource(R.string.settings_evening_change)) }
    Text(stringResource(R.string.settings_evening_reboot), style = MaterialTheme.typography.bodySmall)
    if (!state.exactAlarmAllowed) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.settings_exact_alarm_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                TextButton(onClick = actions.onOpenExactAlarmRationale) {
                    Text(stringResource(R.string.settings_exact_alarm_allow))
                }
            }
        }
    }
    if (picking) {
        EveningTimeDialog(
            initial = time,
            onConfirm = {
                picking = false
                actions.onEveningTimeChange(it)
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun OpenAiSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_openai)
    Text(
        llmStatusText(state.llmStatus),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    Text(
        if (state.apiKey.status == ApiKeyStatus.ABSENT) stringResource(R.string.settings_key_none)
        else stringResource(R.string.settings_key_saved, state.apiKey.masked),
        style = MaterialTheme.typography.bodyMedium,
    )
    // Введённый ключ живёт только в памяти этого поля: без rememberSaveable, чтобы не попасть в
    // сохранённое состояние Activity, и очищается сразу после передачи в ViewModel (16.3).
    var keyInput by remember { mutableStateOf("") }
    OutlinedTextField(
        value = keyInput,
        onValueChange = { keyInput = it.trim() },
        label = { Text(stringResource(R.string.settings_key_label)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                actions.onSaveApiKey(keyInput)
                keyInput = ""
            },
            enabled = keyInput.isNotBlank() && !state.keyBusy,
        ) { Text(stringResource(R.string.settings_key_save)) }
        if (state.apiKey.status != ApiKeyStatus.ABSENT) {
            TextButton(onClick = actions.onRemoveApiKey, enabled = !state.keyBusy) {
                Text(stringResource(R.string.settings_key_remove))
            }
        }
    }
    Text(stringResource(R.string.settings_key_note), style = MaterialTheme.typography.bodySmall)
    var model by remember(state.values.openAiModel) { mutableStateOf(state.values.openAiModel) }
    OutlinedTextField(
        value = model,
        onValueChange = { model = it },
        label = { Text(stringResource(R.string.settings_model_label)) },
        supportingText = { Text(stringResource(R.string.settings_model_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(onClick = { actions.onSaveModel(model) }, enabled = model.trim() != state.values.openAiModel) {
        Text(stringResource(R.string.settings_model_save))
    }
}

@Composable
private fun ConsentSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_consents)
    SwitchRow(
        title = stringResource(R.string.consent_toggle_openai),
        description = stringResource(R.string.consent_toggle_openai_desc),
        checked = state.consent.openAi.enabled,
        onChange = actions.onOpenAiConsentChange,
    )
    SwitchRow(
        title = stringResource(R.string.consent_toggle_curator),
        description = stringResource(R.string.consent_toggle_curator_desc),
        checked = state.consent.curatorNotify.enabled,
        enabled = state.curatorToggleEnabled,
        onChange = actions.onCuratorNotifyChange,
    )
    if (!state.curatorChannelAvailable) {
        Text(stringResource(R.string.settings_curator_unavailable), style = MaterialTheme.typography.bodySmall)
    }
    if (state.consentValid) {
        Text(stringResource(R.string.settings_consent_given), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = actions.onRequestRevoke, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings_revoke))
        }
    } else {
        Text(stringResource(R.string.settings_consent_missing), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = actions.onOpenConsent, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings_open_consent))
        }
    }
}

@Composable
private fun ContactsSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_contacts)
    ContactField(ContactRole.CURATOR, state.contacts.curator.orEmpty(), actions)
    ContactField(ContactRole.TRUSTED_PERSON, state.contacts.trustedPerson.orEmpty(), actions)
    Text(stringResource(R.string.settings_contact_hint), style = MaterialTheme.typography.bodySmall)
    ConfiguredNumber(ContactRole.HELPLINE, state.contacts.helpline)
    ConfiguredNumber(ContactRole.EMERGENCY, state.contacts.emergency)
    ContactNotice.entries.filter { it in state.contactNotices }.forEach { notice ->
        Card(Modifier.fillMaxWidth()) {
            Text(
                stringResource(contactNoticeText(notice)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun DataSection(state: SettingsUiState, actions: SettingsActions) {
    SectionTitle(R.string.settings_section_data)
    Text(stringResource(R.string.settings_retention_title), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        RETENTION_ORDER.forEach { period ->
            RadioRow(
                label = stringResource(retentionText(period)),
                selected = state.values.retention == period,
                onClick = { actions.onRetentionChange(period) },
            )
        }
    }
    Text(stringResource(R.string.settings_retention_info), style = MaterialTheme.typography.bodySmall)
    // Политика_конфиденциальности рядом с «Удалить все данные» (25.4).
    OutlinedButton(
        onClick = actions.onOpenPrivacy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(stringResource(R.string.settings_privacy)) }
    if (state.erasing) {
        Text(
            stringResource(R.string.settings_erasing),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    OutlinedButton(
        onClick = actions.onRequestDeleteAll,
        enabled = !state.erasing,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(stringResource(R.string.settings_delete_all)) }
}

// --- Диалоги ---

@Composable
private fun SettingsDialogs(state: SettingsUiState, actions: SettingsActions) {
    if (state.curatorDialog) {
        val curator = state.contacts.numberFor(ContactRole.CURATOR)
        AlertDialog(
            onDismissRequest = actions.onCancelCuratorNotify,
            title = { Text(stringResource(R.string.settings_curator_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_curator_dialog_body))
                    Text(
                        if (curator != null) stringResource(R.string.settings_curator_dialog_contact, curator)
                        else stringResource(R.string.settings_curator_dialog_no_contact),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = actions.onConfirmCuratorNotify, enabled = state.curatorConfirmEnabled) {
                    Text(stringResource(R.string.settings_curator_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onCancelCuratorNotify) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
    }
    when (state.revokeStep) {
        RevokeStep.CONFIRM -> AlertDialog(
            onDismissRequest = actions.onCancelRevoke,
            title = { Text(stringResource(R.string.settings_revoke_title)) },
            text = { Text(stringResource(R.string.settings_revoke_body)) },
            confirmButton = {
                TextButton(onClick = actions.onConfirmRevoke) { Text(stringResource(R.string.settings_revoke_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = actions.onCancelRevoke) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
        // Закрытие окна без выбора сохраняет записи (1.9).
        RevokeStep.CHOOSE_RECORDS -> AlertDialog(
            onDismissRequest = actions.onKeepRecords,
            title = { Text(stringResource(R.string.settings_records_choice_title)) },
            text = { Text(stringResource(R.string.settings_records_choice_body)) },
            confirmButton = {
                TextButton(onClick = actions.onDeleteRecordsAfterRevoke) {
                    Text(stringResource(R.string.settings_records_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onKeepRecords) { Text(stringResource(R.string.settings_records_keep)) }
            },
        )
        null -> Unit
    }
    if (state.deleteAllDialog) {
        AlertDialog(
            onDismissRequest = actions.onCancelDeleteAll,
            title = { Text(stringResource(R.string.settings_delete_all_title)) },
            text = { Text(stringResource(R.string.settings_delete_all_body)) },
            confirmButton = {
                TextButton(onClick = actions.onConfirmDeleteAll) {
                    Text(stringResource(R.string.settings_delete_all_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onCancelDeleteAll) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EveningTimeDialog(initial: LocalTime, onConfirm: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val picker = rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = DateFormat.is24HourFormat(context),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state = picker) },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(picker.hour, picker.minute)) }) {
                Text(stringResource(R.string.settings_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

// --- Общие элементы ---

@Composable
private fun SectionTitle(@StringRes title: Int) {
    HorizontalDivider()
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun SwitchRow(
    title: String,
    description: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ContactField(role: ContactRole, saved: String, actions: SettingsActions) {
    var number by remember(saved) { mutableStateOf(saved) }
    OutlinedTextField(
        value = number,
        onValueChange = { number = it },
        label = { Text(stringResource(roleName(role))) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(onClick = { actions.onSaveContact(role, number) }, enabled = number.trim() != saved) {
        Text(stringResource(R.string.settings_save))
    }
}

@Composable
private fun ConfiguredNumber(role: ContactRole, number: VerifiedNumber?) {
    if (number == null) return
    val checked = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(currentLocale()).format(number.verifiedAt)
    Text(
        stringResource(R.string.settings_contact_configured, stringResource(roleName(role)), number.number, checked),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun llmStatusText(mode: LlmMode): String = when (mode) {
    LlmMode.Online -> stringResource(R.string.settings_status_online)
    is LlmMode.BaseMode -> stringResource(R.string.settings_status_base, stringResource(reasonText(mode.reason)))
}

@Composable
private fun currentLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

private val RETENTION_ORDER = listOf(
    RetentionPeriod.NONE,
    RetentionPeriod.DAYS_7,
    RetentionPeriod.DAYS_30,
    RetentionPeriod.DAYS_90,
)

@StringRes
private fun retentionText(period: RetentionPeriod): Int = when (period) {
    RetentionPeriod.NONE -> R.string.settings_retention_none
    RetentionPeriod.DAYS_7 -> R.string.settings_retention_7
    RetentionPeriod.DAYS_30 -> R.string.settings_retention_30
    RetentionPeriod.DAYS_90 -> R.string.settings_retention_90
}

@StringRes
private fun reasonText(reason: BaseModeReason): Int = when (reason) {
    BaseModeReason.NO_KEY -> R.string.settings_reason_no_key
    BaseModeReason.NO_CONSENT -> R.string.settings_reason_no_consent
    BaseModeReason.NO_NETWORK -> R.string.settings_reason_no_network
    BaseModeReason.KEY_INVALID -> R.string.settings_reason_key_invalid
    BaseModeReason.TIMEOUT,
    BaseModeReason.HTTP_ERROR,
    BaseModeReason.NETWORK_ERROR,
    BaseModeReason.BAD_FORMAT,
    -> R.string.settings_reason_error
}

@StringRes
private fun roleName(role: ContactRole): Int = when (role) {
    ContactRole.CURATOR -> R.string.home_role_curator
    ContactRole.TRUSTED_PERSON -> R.string.home_role_trusted
    ContactRole.HELPLINE -> R.string.home_role_helpline
    ContactRole.EMERGENCY -> R.string.home_role_emergency
}

@StringRes
private fun contactNoticeText(notice: ContactNotice): Int = when (notice) {
    ContactNotice.HELPLINE_NOT_CONFIGURED -> R.string.settings_notice_helpline_missing
    ContactNotice.EMERGENCY_NOT_CONFIGURED -> R.string.settings_notice_emergency_missing
    ContactNotice.VERIFICATION_STALE -> R.string.settings_notice_stale
}

@StringRes
private fun noticeText(notice: SettingsNotice): Int = when (notice) {
    SettingsNotice.LOAD_FAILED -> R.string.settings_notice_load_failed
    SettingsNotice.SAVE_FAILED -> R.string.settings_notice_save_failed
    SettingsNotice.KEY_SAVED -> R.string.settings_notice_key_saved
    SettingsNotice.KEY_REMOVED -> R.string.settings_notice_key_removed
    SettingsNotice.KEY_SAVE_FAILED -> R.string.settings_notice_key_failed
    SettingsNotice.MODEL_SAVED -> R.string.settings_notice_model_saved
    SettingsNotice.CONTACT_SAVED -> R.string.settings_notice_contact_saved
    SettingsNotice.CONSENT_SAVE_FAILED -> R.string.settings_notice_consent_failed
    SettingsNotice.REVOKE_FAILED -> R.string.settings_notice_revoke_failed
    SettingsNotice.RECORDS_DELETED -> R.string.settings_notice_records_deleted
    SettingsNotice.RECORDS_DELETE_FAILED -> R.string.settings_notice_records_failed
    SettingsNotice.DELETE_ALL_FAILED -> R.string.settings_notice_delete_all_failed
    SettingsNotice.DEVICE_FORGOTTEN -> R.string.settings_notice_device_forgotten
}
