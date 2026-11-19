package app.companion.ui.permission

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.core.permission.AppPermission
import app.companion.core.permission.PermissionStep
import app.companion.ui.R

/**
 * Пояснения и запросы разрешений перед Активной_сессией (Требование 2).
 * [onStartSession] отправляет команду запуска в Sensor_Service; `:ui` не зависит от `:sensors`.
 */
@Composable
fun PermissionRationaleScreen(
    viewModel: PermissionViewModel,
    onStartSession: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val permission = (viewModel.state.value.step as? PermissionStep.SystemDialog)?.permission
            ?: return@rememberLauncherForActivityResult
        val name = manifestPermission(permission)
        val activity = context.findActivity()
        val canAskAgain = !granted && name != null && activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, name)
        viewModel.onSystemDialogResult(permission, granted, canAskAgain)
    }

    // Один системный диалог на одно разрешение (2.1).
    LaunchedEffect(state.step, state.dialogLaunched) {
        val step = state.step as? PermissionStep.SystemDialog ?: return@LaunchedEffect
        if (state.dialogLaunched) return@LaunchedEffect
        val name = manifestPermission(step.permission)
        if (name == null) {
            viewModel.onSystemDialogResult(step.permission, granted = false, canAskAgain = false)
        } else {
            viewModel.onSystemDialogLaunched()
            launcher.launch(name)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResumed() }

    // Всё выдано: сессия начинается без сообщения.
    LaunchedEffect(state.outcome) {
        if (state.outcome?.allGranted == true) viewModel.onStart(onStartSession)
    }

    val openSettings: () -> Unit = {
        try {
            context.startActivity(appPermissionSettingsIntent(context))
        } catch (_: ActivityNotFoundException) {
            // Страница настроек недоступна: экран остаётся, повторная проверка будет при возврате.
        }
    }
    PermissionContent(
        state = state,
        onExplained = viewModel::onExplained,
        onSkip = viewModel::onSkip,
        onOpenSettingsStep = {
            viewModel.onSettingsOpened()
            openSettings()
        },
        onOpenSettings = openSettings,
        onStart = { viewModel.onStart(onStartSession) },
        onBack = onBack,
    )
}

@Composable
fun PermissionContent(
    state: PermissionUiState,
    onExplained: () -> Unit,
    onSkip: () -> Unit,
    onOpenSettingsStep: () -> Unit,
    onOpenSettings: () -> Unit,
    onStart: () -> Unit,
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
                stringResource(R.string.permission_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            when (val step = state.step) {
                is PermissionStep.Explain -> Explanation(step.permission, onExplained, onSkip)
                is PermissionStep.SystemDialog -> Text(
                    stringResource(R.string.permission_system_dialog),
                    style = MaterialTheme.typography.bodyLarge,
                )
                is PermissionStep.OpenSettings -> SettingsStep(step.permission, onOpenSettingsStep, onSkip)
                PermissionStep.Recheck -> Text(
                    stringResource(R.string.permission_recheck),
                    style = MaterialTheme.typography.bodyLarge,
                )
                null -> state.outcome?.let { Outcome(it, onOpenSettings, onStart, onBack) }
            }
        }
    }
}

@Composable
private fun Explanation(permission: AppPermission, onContinue: () -> Unit, onSkip: () -> Unit) {
    PermissionHeader(permission)
    Text(stringResource(R.string.permission_you_decide), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.action_continue))
    }
    OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.permission_not_now))
    }
}

@Composable
private fun SettingsStep(permission: AppPermission, onOpenSettings: () -> Unit, onSkip: () -> Unit) {
    PermissionHeader(permission)
    Text(stringResource(R.string.permission_settings_explain), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.permission_open_settings))
    }
    OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.permission_not_now))
    }
}

/** Название разрешения и функция, для которой оно нужно (2.1). */
@Composable
private fun PermissionHeader(permission: AppPermission) {
    Text(
        stringResource(permissionName(permission)),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
    )
    Text(stringResource(permissionReason(permission)), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Outcome(
    outcome: PermissionOutcome,
    onOpenSettings: () -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
) {
    val messages = buildList {
        if (outcome.notificationsMissing) {
            add(R.string.permission_no_notifications_title to R.string.permission_no_notifications_body)
        }
        if (outcome.noSensors) add(R.string.permission_no_sensors_title to R.string.permission_no_sensors_body)
        if (outcome.microphoneOnly) add(R.string.permission_mic_only_title to R.string.permission_no_camera_features)
        if (outcome.cameraOnly) add(R.string.permission_camera_only_title to R.string.permission_no_mic_features)
    }
    messages.forEach { (title, body) -> Message(title, body) }
    when {
        outcome.canStart && !outcome.allGranted -> {
            // Сообщение остаётся, пока Пользователь его не закроет (2.2, 2.3).
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_start_anyway))
            }
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_open_settings))
            }
        }
        !outcome.canStart -> {
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_open_settings))
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_back_home))
            }
        }
    }
}

@Composable
private fun Message(@StringRes title: Int, @StringRes body: Int) {
    Card(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@StringRes
private fun permissionName(permission: AppPermission): Int = when (permission) {
    AppPermission.CAMERA -> R.string.permission_camera_name
    AppPermission.MICROPHONE -> R.string.permission_microphone_name
    AppPermission.NOTIFICATIONS -> R.string.permission_notifications_name
}

@StringRes
private fun permissionReason(permission: AppPermission): Int = when (permission) {
    AppPermission.CAMERA -> R.string.permission_camera_reason
    AppPermission.MICROPHONE -> R.string.permission_microphone_reason
    AppPermission.NOTIFICATIONS -> R.string.permission_notifications_reason
}
