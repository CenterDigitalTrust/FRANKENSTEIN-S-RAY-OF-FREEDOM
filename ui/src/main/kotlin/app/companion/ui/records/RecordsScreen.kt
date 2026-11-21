package app.companion.ui.records

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.core.record.RecordId
import app.companion.ui.R

/**
 * Список Записей_сессий (15.4, 15.5, 15.7): от новых к старым или сообщение «записей нет»,
 * открытие записи, удаление с подтверждением, отметка записей и экспорт выбранных.
 * Список перечитывается при каждом показе экрана, в том числе после удаления записи на экране записи.
 */
@Composable
fun RecordsScreen(viewModel: RecordsViewModel, onOpen: (RecordId) -> Unit, onBack: () -> Unit) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    RecordsContent(
        state = state,
        onOpen = onOpen,
        onToggleSelected = viewModel::onToggleSelected,
        onRequestDelete = viewModel::onRequestDelete,
        onConfirmDelete = viewModel::onConfirmDelete,
        onCancelDelete = viewModel::onCancelDelete,
        onExport = viewModel::onExport,
        onRetry = viewModel::refresh,
        onDismissNotice = viewModel::onDismissNotice,
        onBack = onBack,
    )
}

@Composable
fun RecordsContent(
    state: RecordsUiState,
    onOpen: (RecordId) -> Unit,
    onToggleSelected: (RecordId) -> Unit,
    onRequestDelete: (RecordId) -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onExport: () -> Unit,
    onRetry: () -> Unit,
    onDismissNotice: (RecordsNotice) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.screen_records),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            state.notices.forEach { notice ->
                NoticeCard(notice, onRetry = onRetry, onDismiss = { onDismissNotice(notice) })
            }
            when {
                state.loading && state.items.isEmpty() ->
                    Text(stringResource(R.string.records_loading), style = MaterialTheme.typography.bodyLarge)
                state.empty -> Text(
                    stringResource(R.string.records_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                state.items.isNotEmpty() ->
                    Text(stringResource(R.string.records_hint), style = MaterialTheme.typography.bodyMedium)
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.items, key = { it.id.value }) { item ->
                    RecordRow(
                        item = item,
                        selected = item.id in state.selected,
                        onOpen = { onOpen(item.id) },
                        onToggle = { onToggleSelected(item.id) },
                        onDelete = { onRequestDelete(item.id) },
                    )
                }
            }
            if (state.items.isNotEmpty()) {
                Button(
                    onClick = onExport,
                    enabled = state.canExport,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Text(stringResource(R.string.records_export, state.selected.size))
                }
                Text(
                    stringResource(if (state.selected.isEmpty()) R.string.records_export_choose else R.string.records_export_info),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_back_home))
            }
        }
    }
    if (state.confirmDelete != null) {
        DeleteDialog(onConfirm = onConfirmDelete, onCancel = onCancelDelete)
    }
}

@Composable
private fun RecordRow(
    item: RecordItem,
    selected: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val title = stringResource(kindText(item.kind))
    val started = dateTimeText(item.startedAt)
    val selectDescription = stringResource(R.string.records_select_description, title, started)
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggle() },
                modifier = Modifier.semantics { contentDescription = selectDescription },
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(started, style = MaterialTheme.typography.bodyMedium)
                Text(durationText(item.durationSeconds), style = MaterialTheme.typography.bodyMedium)
                if (item.interrupted) {
                    Text(stringResource(R.string.records_interrupted), style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.records_delete)) }
        }
    }
}

/** Диалог подтверждения удаления одной записи (15.5); общий для списка и экрана записи. */
@Composable
internal fun DeleteDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.records_delete_title)) },
        text = { Text(stringResource(R.string.records_delete_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.records_delete_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.records_cancel)) } },
    )
}

@Composable
private fun NoticeCard(notice: RecordsNotice, onRetry: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(noticeText(notice)),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (notice == RecordsNotice.LOAD_FAILED) {
                    Button(onClick = onRetry) { Text(stringResource(R.string.records_retry)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.records_dismiss)) }
            }
        }
    }
}

@StringRes
private fun noticeText(notice: RecordsNotice): Int = when (notice) {
    RecordsNotice.LOAD_FAILED -> R.string.records_load_failed
    RecordsNotice.DELETE_FAILED -> R.string.records_delete_failed
    RecordsNotice.EXPORT_FAILED -> R.string.records_export_failed
}
