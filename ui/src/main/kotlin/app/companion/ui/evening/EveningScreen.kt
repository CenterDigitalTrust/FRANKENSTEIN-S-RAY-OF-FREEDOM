package app.companion.ui.evening

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.core.escalation.ContactRole
import app.companion.core.plan.TomorrowPlan
import app.companion.core.record.DayRating
import app.companion.core.record.DaySummary
import app.companion.core.record.Speaker
import app.companion.ui.R

/**
 * Экран вечернего диалога (12, 13, 21): чат реплик, этап 1–6, кнопки оценки, ввод текста, «Пропустить вопрос»
 * и «Завершить диалог», отметка «базовый режим», План_на_завтра и Итог_дня с выбором подписи.
 * Системная кнопка «Назад» во время диалога завершает его с сохранением состоявшейся части (12.12, 21.4).
 */
@Composable
fun EveningScreen(viewModel: EveningViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Во время диалога «Назад» = «Завершить диалог»; при неудачном сохранении ждём «Повторить» или «Не сохранять».
    BackHandler(enabled = state.controlsVisible || (state.dialogueEnded && !state.saved && !state.discarded)) {
        viewModel.onFinish()
    }
    EveningContent(
        state = state,
        onRating = viewModel::onRating,
        onSendText = viewModel::onSendText,
        onSkip = viewModel::onSkip,
        onFinish = viewModel::onFinish,
        onSignChoice = viewModel::onSignChoice,
        onListen = viewModel::onListen,
        onRetrySave = viewModel::onRetrySave,
        onDiscard = viewModel::onDiscard,
        onRetryStart = viewModel::onRetryStart,
        onDismissNotice = viewModel::onDismissNotice,
        onBack = onBack,
    )
}

@Composable
fun EveningContent(
    state: EveningUiState,
    onRating: (Int) -> Unit,
    onSendText: (String) -> Boolean,
    onSkip: () -> Unit,
    onFinish: () -> Unit,
    onSignChoice: (Boolean) -> Unit,
    onListen: () -> Unit,
    onRetrySave: () -> Unit,
    onDiscard: () -> Unit,
    onRetryStart: () -> Unit,
    onDismissNotice: (EveningNotice) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.screen_evening),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            state.stage?.let { n ->
                Text(
                    stringResource(R.string.evening_stage, n, stringResource(stageName(n))),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            state.baseModeLabel?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
            if (state.textMode) Text(stringResource(R.string.evening_text_mode), style = MaterialTheme.typography.bodySmall)

            when {
                state.starting -> Text(stringResource(R.string.evening_starting), style = MaterialTheme.typography.bodyLarge)
                state.startFailed -> {
                    Text(stringResource(R.string.evening_start_failed), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onRetryStart) { Text(stringResource(R.string.evening_retry)) }
                    OutlinedButton(onClick = onBack) { Text(stringResource(R.string.evening_back_home)) }
                }
                else -> DialogueBody(
                    state, onRating, onSendText, onSkip, onFinish, onSignChoice, onListen, onRetrySave, onDiscard,
                    onDismissNotice, onBack, Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DialogueBody(
    state: EveningUiState,
    onRating: (Int) -> Unit,
    onSendText: (String) -> Boolean,
    onSkip: () -> Unit,
    onFinish: () -> Unit,
    onSignChoice: (Boolean) -> Unit,
    onListen: () -> Unit,
    onRetrySave: () -> Unit,
    onDiscard: () -> Unit,
    onDismissNotice: (EveningNotice) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    val listState = rememberLazyListState()
    val extra = (if (state.plan != null) 1 else 0) + (if (state.summary != null) 1 else 0)
    val total = state.chat.size + extra
    LaunchedEffect(total) { if (total > 0) listState.animateScrollToItem(total - 1) }

    LazyColumn(state = listState, modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.chat) { line -> ChatBubble(line) }
        state.plan?.let { plan -> item { PlanCard(plan, state.noRecommendations) } }
        state.summary?.let { summary -> item { SummaryCard(summary, state.awaitingSignature, onSignChoice) } }
    }

    state.notices.forEach { notice -> NoticeCard(notice, state.saving, onRetrySave, onDiscard, onDismissNotice) }

    if (state.dialogueEnded) {
        when {
            state.saving -> Text(stringResource(R.string.evening_saving), style = MaterialTheme.typography.bodyLarge)
            state.saved || state.discarded -> {
                Text(
                    stringResource(if (state.saved) R.string.evening_saved else R.string.evening_discarded),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.evening_back_home)) }
            }
        }
        return
    }

    if (state.ratingButtons) RatingRow(onRating)
    if (state.listening) {
        Text(
            stringResource(R.string.evening_listening),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    } else if (state.canListen) {
        OutlinedButton(onClick = onListen) { Text(stringResource(R.string.evening_listen_again)) }
    }
    TextInput(state, onSendText)
    // «Пропустить вопрос» и «Завершить диалог» видны всё время диалога (12.12).
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onSkip, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.evening_skip)) }
        OutlinedButton(onClick = onFinish, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.evening_finish)) }
    }
}

@Composable
private fun ChatBubble(line: ChatLine) {
    val agent = line.speaker == Speaker.AGENT
    Card(Modifier.fillMaxWidth().padding(start = if (agent) 0.dp else 32.dp, end = if (agent) 32.dp else 0.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(if (agent) R.string.evening_agent else R.string.evening_you),
                style = MaterialTheme.typography.labelMedium,
            )
            val text = if (line.skipped) stringResource(R.string.evening_skipped) else line.text.orEmpty()
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun RatingRow(onRating: (Int) -> Unit) {
    Text(stringResource(R.string.evening_rating_title), style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        for (v in 1..5) {
            val description = stringResource(R.string.evening_rating_button, v)
            Button(onClick = { onRating(v) }, modifier = Modifier.weight(1f).semantics { contentDescription = description }) {
                Text(v.toString())
            }
        }
    }
}

@Composable
private fun TextInput(state: EveningUiState, onSendText: (String) -> Boolean) {
    var text by rememberSaveable { mutableStateOf("") }
    val tooLong = text.trim().length > state.inputLimit
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.evening_input_label)) },
        supportingText = { Text(stringResource(R.string.evening_input_counter, text.trim().length, state.inputLimit)) },
        isError = tooLong || state.inputError != null,
        maxLines = 4,
    )
    when {
        tooLong || state.inputError == InputError.TOO_LONG ->
            Text(stringResource(R.string.evening_input_too_long, state.inputLimit), color = MaterialTheme.colorScheme.error)
        state.inputError == InputError.EMPTY ->
            Text(stringResource(R.string.evening_input_empty), color = MaterialTheme.colorScheme.error)
    }
    Button(
        onClick = { if (onSendText(text)) text = "" },
        enabled = text.isNotBlank() && !tooLong,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.evening_send)) }
}

@Composable
private fun PlanCard(plan: TomorrowPlan, noRecommendations: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.evening_plan_title), style = MaterialTheme.typography.titleMedium)
            if (noRecommendations || plan.recommendations.isEmpty()) {
                Text(stringResource(R.string.evening_plan_none), style = MaterialTheme.typography.bodyMedium)
            }
            plan.recommendations.forEach { Text("• ${it.text}", style = MaterialTheme.typography.bodyMedium) }
            Text(stringResource(R.string.evening_plan_call, stringResource(roleText(plan.callRole))), style = MaterialTheme.typography.bodyMedium)
            if (plan.avoid.isNotEmpty()) {
                Text(stringResource(R.string.evening_plan_avoid), style = MaterialTheme.typography.titleSmall)
                plan.avoid.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun SummaryCard(summary: DaySummary, awaitingSignature: Boolean, onSignChoice: (Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.evening_summary_title), style = MaterialTheme.typography.titleMedium)
            val rating = summary.rating
            Text(
                if (rating is DayRating.Value) stringResource(R.string.evening_summary_rating, rating.v)
                else stringResource(R.string.evening_summary_rating_none),
                style = MaterialTheme.typography.bodyMedium,
            )
            SummaryList(R.string.evening_summary_went_well, summary.wentWell)
            SummaryList(R.string.evening_summary_difficult, summary.difficult)
            summary.plan?.let { plan ->
                Text(stringResource(R.string.evening_plan_title), style = MaterialTheme.typography.titleSmall)
                plan.recommendations.forEach { Text("• ${it.text}", style = MaterialTheme.typography.bodyMedium) }
                Text(stringResource(R.string.evening_plan_call, stringResource(roleText(plan.callRole))), style = MaterialTheme.typography.bodyMedium)
            }
            if (awaitingSignature) {
                Text(stringResource(R.string.evening_sign_question), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { onSignChoice(true) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.evening_sign_save))
                }
                OutlinedButton(onClick = { onSignChoice(false) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.evening_sign_none))
                }
            }
        }
    }
}

@Composable
private fun SummaryList(@StringRes title: Int, items: List<String>) {
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
    if (items.isEmpty()) Text(stringResource(R.string.evening_summary_nothing), style = MaterialTheme.typography.bodyMedium)
    items.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun NoticeCard(
    notice: EveningNotice,
    saving: Boolean,
    onRetrySave: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: (EveningNotice) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(noticeText(notice)), style = MaterialTheme.typography.bodyMedium)
            if (notice == EveningNotice.RECORD_SAVE_FAILED) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRetrySave, enabled = !saving) { Text(stringResource(R.string.evening_retry)) }
                    TextButton(onClick = onDiscard, enabled = !saving) { Text(stringResource(R.string.evening_discard)) }
                }
            } else {
                TextButton(onClick = { onDismiss(notice) }) { Text(stringResource(R.string.home_dismiss)) }
            }
        }
    }
}

@StringRes
private fun stageName(n: Int): Int = when (n) {
    1 -> R.string.evening_stage_1
    2 -> R.string.evening_stage_2
    3 -> R.string.evening_stage_3
    4 -> R.string.evening_stage_4
    5 -> R.string.evening_stage_5
    else -> R.string.evening_stage_6
}

@StringRes
private fun noticeText(notice: EveningNotice): Int = when (notice) {
    EveningNotice.SIGNING_FAILED -> R.string.evening_notice_signing
    EveningNotice.PLAN_SAVE_FAILED -> R.string.evening_notice_plan
    EveningNotice.RECORD_SAVE_FAILED -> R.string.evening_notice_record
}

@StringRes
private fun roleText(role: ContactRole): Int = when (role) {
    ContactRole.CURATOR -> R.string.home_role_curator
    ContactRole.TRUSTED_PERSON -> R.string.home_role_trusted
    ContactRole.HELPLINE -> R.string.home_role_helpline
    ContactRole.EMERGENCY -> R.string.home_role_emergency
}
