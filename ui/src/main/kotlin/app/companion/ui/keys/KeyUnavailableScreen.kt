package app.companion.ui.keys

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.ui.R

/**
 * Показывает [readable], если сохранённые записи читаются, и экран «Сохранённые записи нельзя прочитать»
 * (15.11), если ключ шифрования недоступен. Пока идёт проверка, показывается короткое сообщение.
 * [onBack] («Не сейчас») ничего не удаляет; [onAllDataDeleted] вызывается после удачного «Удалить все данные».
 */
@Composable
fun KeyUnavailableGate(
    viewModel: KeyUnavailableViewModel,
    onBack: () -> Unit,
    onAllDataDeleted: () -> Unit,
    readable: @Composable () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when {
        state.checking -> CheckingContent()
        state.unreadable -> KeyUnavailableScreen(viewModel, onBack, onAllDataDeleted)
        else -> readable()
    }
}

@Composable
fun KeyUnavailableScreen(viewModel: KeyUnavailableViewModel, onBack: () -> Unit, onAllDataDeleted: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val deleted by rememberUpdatedState(onAllDataDeleted)
    KeyUnavailableContent(
        state = state,
        onRequestDeleteAll = viewModel::onRequestDeleteAll,
        onConfirmDeleteAll = { viewModel.onConfirmDeleteAll { deleted() } },
        onCancelDeleteAll = viewModel::onCancelDeleteAll,
        onDismissFailure = viewModel::onDismissFailure,
        onBack = onBack,
    )
}

@Composable
fun KeyUnavailableContent(
    state: KeyUnavailableUiState,
    onRequestDeleteAll: () -> Unit,
    onConfirmDeleteAll: () -> Unit,
    onCancelDeleteAll: () -> Unit,
    onDismissFailure: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.key_unavailable_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.key_unavailable_body), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.key_unavailable_kept), style = MaterialTheme.typography.bodyLarge)
            if (state.deleteFailed) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.settings_notice_delete_all_failed),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        TextButton(onClick = onDismissFailure) { Text(stringResource(R.string.settings_dismiss)) }
                    }
                }
            }
            if (state.erasing) {
                Text(
                    stringResource(R.string.settings_erasing),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(
                onClick = onRequestDeleteAll,
                enabled = !state.erasing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Text(stringResource(R.string.settings_delete_all))
            }
            OutlinedButton(
                onClick = onBack,
                enabled = !state.erasing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.key_unavailable_later))
            }
        }
    }
    if (state.confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = onCancelDeleteAll,
            title = { Text(stringResource(R.string.settings_delete_all_title)) },
            text = { Text(stringResource(R.string.settings_delete_all_body)) },
            confirmButton = {
                TextButton(onClick = onConfirmDeleteAll) { Text(stringResource(R.string.settings_delete_all_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = onCancelDeleteAll) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
    }
}

@Composable
private fun CheckingContent() {
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text(stringResource(R.string.key_unavailable_checking), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
