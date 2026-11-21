package app.companion.ui.settings

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.ui.R

/**
 * Пояснение о разрешении на Точный_будильник при первой настройке Вечернего_напоминания (12.23).
 * Кнопка открывает системную страницу «Будильники и напоминания» для Companion_App. Когда Пользователь
 * возвращается с выданным разрешением, экран закрывается сам. «Не сейчас» оставляет неточный будильник (12.24).
 */
@Composable
fun ExactAlarmRationaleScreen(viewModel: ExactAlarmRationaleViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val done by rememberUpdatedState(onDone)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResumed() }
    LaunchedEffect(state.allowed) { if (state.allowed) done() }
    ExactAlarmRationaleContent(
        state = state,
        onOpenSettings = {
            try {
                context.startActivity(exactAlarmSettingsIntent(context))
            } catch (_: ActivityNotFoundException) {
                viewModel.onOpenFailed()
            }
        },
        onNotNow = onDone,
    )
}

@Composable
fun ExactAlarmRationaleContent(state: ExactAlarmRationaleUiState, onOpenSettings: () -> Unit, onNotNow: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.exact_alarm_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.exact_alarm_body), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.exact_alarm_without), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.exact_alarm_later), style = MaterialTheme.typography.bodyMedium)
            if (state.openFailed) {
                Text(
                    stringResource(R.string.exact_alarm_open_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.exact_alarm_open))
            }
            OutlinedButton(onClick = onNotNow, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.exact_alarm_not_now))
            }
        }
    }
}
