package app.companion.ui.session

import android.content.ActivityNotFoundException
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.ui.R
import app.companion.ui.permission.appPermissionSettingsIntent

/**
 * Экран Активной_сессии: состояние датчиков, «На паузе», статусы и кнопки управления (3.2–3.6, 4.7).
 * [onOpenConsent] ведёт на экран согласия (1.4), [onBack] — на главный экран.
 */
@Composable
fun SessionScreen(viewModel: SessionViewModel, onOpenConsent: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openSettings: () -> Unit = {
        try {
            context.startActivity(appPermissionSettingsIntent(context))
        } catch (_: ActivityNotFoundException) {
            // Страница настроек недоступна: сообщение остаётся на экране.
        }
    }
    SessionContent(
        state = state,
        onButton = viewModel::onButton,
        onDismissNotice = viewModel::onDismissNotice,
        onOpenSettings = openSettings,
        onOpenConsent = onOpenConsent,
        onBack = onBack,
    )
}

@Composable
fun SessionContent(
    state: SessionUiState,
    onButton: (SessionButton) -> Unit,
    onDismissNotice: (SessionNotice) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenConsent: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.screen_session),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            state.notices.forEach { notice -> NoticeCard(notice, onDismissNotice, onOpenSettings, onOpenConsent) }

            if (!state.active) {
                Text(stringResource(R.string.session_not_running), style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.permission_back_home))
                }
                return@Column
            }

            Column(
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.paused) {
                    Text(stringResource(R.string.session_paused), style = MaterialTheme.typography.titleMedium)
                }
                SensorRow(R.string.permission_camera_name, state.cameraActive)
                SensorRow(R.string.permission_microphone_name, state.micActive)
            }
            state.statuses.forEach { note ->
                Text(
                    stringResource(statusText(note)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            state.buttons.forEach { button ->
                if (button == SessionButton.STOP) {
                    OutlinedButton(onClick = { onButton(button) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(buttonText(button)))
                    }
                } else {
                    Button(onClick = { onButton(button) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(buttonText(button)))
                    }
                }
            }
        }
    }
}

@Composable
private fun SensorRow(@StringRes name: Int, active: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(name), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            stringResource(if (active) R.string.session_sensor_on else R.string.session_sensor_off),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun NoticeCard(
    notice: SessionNotice,
    onDismiss: (SessionNotice) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenConsent: () -> Unit,
) {
    val (title, body) = noticeText(notice)
    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
            when (notice) {
                SessionNotice.NO_SENSORS, SessionNotice.ALL_REVOKED, SessionNotice.NOTIFICATIONS_REQUIRED ->
                    Button(onClick = onOpenSettings) { Text(stringResource(R.string.permission_open_settings)) }
                SessionNotice.CONSENT_REQUIRED ->
                    Button(onClick = onOpenConsent) { Text(stringResource(R.string.session_open_consent)) }
                else -> Unit
            }
            TextButton(onClick = { onDismiss(notice) }) { Text(stringResource(R.string.home_dismiss)) }
        }
    }
}

@StringRes
private fun buttonText(button: SessionButton): Int = when (button) {
    SessionButton.PAUSE -> R.string.session_pause
    SessionButton.PAUSE_15 -> R.string.session_pause_15
    SessionButton.PAUSE_30 -> R.string.session_pause_30
    SessionButton.PAUSE_60 -> R.string.session_pause_60
    SessionButton.RESUME -> R.string.session_resume
    SessionButton.STOP -> R.string.session_stop
}

@StringRes
private fun statusText(note: SessionStatusNote): Int = when (note) {
    SessionStatusNote.CAMERA_UNAVAILABLE -> R.string.session_status_camera_unavailable
    SessionStatusNote.MIC_UNAVAILABLE -> R.string.session_status_mic_unavailable
    SessionStatusNote.BATTERY_ECONOMY -> R.string.session_status_battery
    SessionStatusNote.VOICE_UNAVAILABLE_LANGUAGE -> R.string.session_status_voice_language
    SessionStatusNote.VOICE_TEMPORARILY_UNAVAILABLE -> R.string.session_status_voice_temporary
    SessionStatusNote.TEXT_PROMPTS -> R.string.session_status_text_prompts
}

/** Заголовок и текст сообщения. */
private fun noticeText(notice: SessionNotice): Pair<Int, Int> = when (notice) {
    SessionNotice.CONSENT_REQUIRED -> R.string.session_msg_consent_title to R.string.session_msg_consent_body
    SessionNotice.NOTIFICATIONS_REQUIRED ->
        R.string.permission_no_notifications_title to R.string.permission_no_notifications_body
    SessionNotice.NO_SENSORS -> R.string.permission_no_sensors_title to R.string.session_msg_no_sensors_body
    SessionNotice.NO_CAMERA -> R.string.session_msg_no_camera_title to R.string.permission_no_camera_features
    SessionNotice.NO_MIC -> R.string.session_msg_no_mic_title to R.string.permission_no_mic_features
    SessionNotice.CAMERA_REVOKED -> R.string.session_msg_camera_revoked_title to R.string.permission_no_camera_features
    SessionNotice.MIC_REVOKED -> R.string.session_msg_mic_revoked_title to R.string.permission_no_mic_features
    SessionNotice.ALL_REVOKED -> R.string.session_msg_all_revoked_title to R.string.session_msg_all_revoked_body
    SessionNotice.RESUME_FAILED_CAMERA -> R.string.session_msg_resume_failed_title to R.string.session_msg_resume_failed_camera
    SessionNotice.RESUME_FAILED_MIC -> R.string.session_msg_resume_failed_title to R.string.session_msg_resume_failed_mic
}
