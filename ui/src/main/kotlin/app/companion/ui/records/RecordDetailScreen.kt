package app.companion.ui.records

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.DayRating
import app.companion.core.record.EveningRecord
import app.companion.core.record.Speaker
import app.companion.core.record.TomorrowPlanRecord
import app.companion.core.record.TriggerOutcome
import app.companion.ui.R

/**
 * Одна Запись_сессии (15.4, 15.5, 21.6): время, длительность и содержимое записи; для записи вечернего диалога —
 * Итог_дня и результат проверки подписи. Удаление с подтверждением; после удаления [onDeleted] возвращает к списку.
 */
@Composable
fun RecordDetailScreen(viewModel: RecordDetailViewModel, onDeleted: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.deleted) { if (state.deleted) onDeleted() }
    RecordDetailContent(
        state = state,
        onRequestDelete = viewModel::onRequestDelete,
        onConfirmDelete = viewModel::onConfirmDelete,
        onCancelDelete = viewModel::onCancelDelete,
        onRetry = viewModel::onRetry,
        onBack = onBack,
    )
}

@Composable
fun RecordDetailContent(
    state: RecordDetailUiState,
    onRequestDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onRetry: () -> Unit,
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
            val item = state.item
            Text(
                stringResource(item?.let { kindText(it.kind) } ?: R.string.screen_records),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            when {
                state.loading -> Text(stringResource(R.string.records_loading), style = MaterialTheme.typography.bodyLarge)
                state.loadFailed -> {
                    Text(stringResource(R.string.record_load_failed), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onRetry) { Text(stringResource(R.string.records_retry)) }
                }
                state.notFound || state.deleted ->
                    Text(stringResource(R.string.record_not_found), style = MaterialTheme.typography.bodyLarge)
            }
            if (item != null) {
                Text(dateTimeText(item.startedAt), style = MaterialTheme.typography.titleMedium)
                Text(durationText(item.durationSeconds), style = MaterialTheme.typography.bodyMedium)
                if (item.interrupted) {
                    Text(stringResource(R.string.records_interrupted), style = MaterialTheme.typography.bodyMedium)
                }
            }
            when (val record = state.record) {
                is ActiveSessionRecord -> ActiveSessionBody(record)
                is EveningRecord -> EveningBody(record, state.integrity)
                null -> Unit
            }
            if (state.deleteFailed) {
                Text(
                    stringResource(R.string.records_delete_failed),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (state.record != null) {
                OutlinedButton(onClick = onRequestDelete, enabled = !state.deleting, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.records_delete))
                }
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.record_back_to_list))
            }
        }
    }
    if (state.confirmDelete) {
        DeleteDialog(onConfirm = onConfirmDelete, onCancel = onCancelDelete)
    }
}

@Composable
private fun ActiveSessionBody(record: ActiveSessionRecord) {
    Text(stringResource(R.string.record_positive, record.positiveCount), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.record_pauses, record.pauses.size), style = MaterialTheme.typography.bodyMedium)
    Section(R.string.record_triggers_title) {
        if (record.triggers.isEmpty()) {
            Text(stringResource(R.string.record_triggers_none), style = MaterialTheme.typography.bodyMedium)
        }
        record.triggers.forEach { t ->
            Text(
                stringResource(R.string.record_trigger_line, timeText(t.at), t.scenarioId, stringResource(levelText(t.level))),
                style = MaterialTheme.typography.bodyMedium,
            )
            val prompt = t.promptText
            if (t.outcome == TriggerOutcome.SPOKEN && prompt != null) {
                Text(stringResource(R.string.record_prompt, prompt), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun EveningBody(record: EveningRecord, integrity: IntegrityStatus?) {
    val summary = record.summary
    if (summary != null) {
        Section(R.string.evening_summary_title) {
            integrity?.let { IntegrityLine(it) }
            val rating = summary.summary.rating
            Text(
                if (rating is DayRating.Value) stringResource(R.string.evening_summary_rating, rating.v)
                else stringResource(R.string.evening_summary_rating_none),
                style = MaterialTheme.typography.bodyMedium,
            )
            BulletList(R.string.evening_summary_went_well, summary.summary.wentWell)
            BulletList(R.string.evening_summary_difficult, summary.summary.difficult)
        }
    } else {
        val rating = record.rating
        Text(
            if (rating is DayRating.Value) stringResource(R.string.evening_summary_rating, rating.v)
            else stringResource(R.string.evening_summary_rating_none),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    (record.plan ?: summary?.summary?.plan)?.let { PlanSection(it) }
    if (record.situations.isNotEmpty()) {
        Section(R.string.record_situations_title) {
            record.situations.forEach { s ->
                Text(s.description, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.record_situation_advice, s.advice), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (record.turns.isNotEmpty()) {
        Section(R.string.record_dialogue_title) {
            record.turns.forEach { turn ->
                val speaker = stringResource(if (turn.speaker == Speaker.AGENT) R.string.record_speaker_agent else R.string.record_speaker_user)
                val text = when {
                    turn.skipped -> stringResource(R.string.record_skipped)
                    else -> turn.text.orEmpty()
                }
                Text("$speaker: $text", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun IntegrityLine(status: IntegrityStatus) {
    Text(
        stringResource(
            when (status) {
                IntegrityStatus.CONFIRMED -> R.string.record_integrity_confirmed
                IntegrityStatus.BROKEN -> R.string.record_integrity_broken
                IntegrityStatus.UNSIGNED -> R.string.record_integrity_unsigned
            },
        ),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun PlanSection(plan: TomorrowPlanRecord) {
    Section(R.string.evening_plan_title) {
        if (plan.recommendations.isEmpty()) {
            Text(stringResource(R.string.evening_plan_none), style = MaterialTheme.typography.bodyMedium)
        }
        plan.recommendations.forEach { Text("• ${it.text}", style = MaterialTheme.typography.bodyMedium) }
        Text(stringResource(R.string.evening_plan_call, stringResource(roleText(plan.callRole))), style = MaterialTheme.typography.bodyMedium)
        if (plan.avoid.isNotEmpty()) BulletList(R.string.evening_plan_avoid, plan.avoid)
    }
}

@Composable
private fun BulletList(@StringRes title: Int, items: List<String>) {
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
    if (items.isEmpty()) Text(stringResource(R.string.evening_summary_nothing), style = MaterialTheme.typography.bodyMedium)
    items.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun Section(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
