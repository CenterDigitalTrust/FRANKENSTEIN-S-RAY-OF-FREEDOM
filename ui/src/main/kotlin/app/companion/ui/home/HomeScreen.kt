package app.companion.ui.home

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
import androidx.compose.material3.HorizontalDivider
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
import app.companion.core.escalation.ContactRole
import app.companion.ui.R

/** Разделы, доступные с главного экрана. */
enum class HomeEntry(@param:StringRes val title: Int) {
    SESSION(R.string.screen_session),
    EVENING(R.string.screen_evening),
    RECORDS(R.string.screen_records),
    SETTINGS(R.string.screen_settings),
    ABOUT(R.string.screen_about),
    HELP(R.string.screen_help),
}

/**
 * Главный экран. [onStart] ведёт к проверке разрешений и запуску сессии (2.1, 3.1),
 * [onCall] открывает системное приложение «Телефон» для контакта «кому позвонить» (13.5).
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onStart: () -> Unit,
    onCall: (ContactRole) -> Unit,
    onOpen: (HomeEntry) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    HomeContent(
        state = state,
        onStart = onStart,
        onNotSuitable = viewModel::onNotSuitable,
        onDone = viewModel::onDone,
        onDismissMarkError = viewModel::onDismissMarkError,
        onDismissInterrupted = viewModel::onDismissInterrupted,
        onCall = onCall,
        onOpen = onOpen,
    )
}

@Composable
fun HomeContent(
    state: HomeUiState,
    onStart: () -> Unit,
    onNotSuitable: (String) -> Unit,
    onDone: (String) -> Unit,
    onDismissMarkError: () -> Unit,
    onDismissInterrupted: () -> Unit,
    onCall: (ContactRole) -> Unit,
    onOpen: (HomeEntry) -> Unit,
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
                stringResource(R.string.screen_home),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            if (state.interrupted) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.home_interrupted), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onDismissInterrupted) { Text(stringResource(R.string.home_dismiss)) }
                    }
                }
            }
            Text(
                stringResource(statusText(state.status)),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (state.startEnabled) {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.home_start))
                }
            } else {
                Button(onClick = { onOpen(HomeEntry.SESSION) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.home_open_session))
                }
            }
            if (state.baseMode) {
                Text(stringResource(R.string.home_base_mode), style = MaterialTheme.typography.bodyMedium)
            }

            HorizontalDivider()
            PlanSection(state, onNotSuitable, onDone, onDismissMarkError, onCall)

            HorizontalDivider()
            HomeEntry.entries.filter { it != HomeEntry.SESSION }.forEach { entry ->
                OutlinedButton(onClick = { onOpen(entry) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(entry.title))
                }
            }
        }
    }
}

@Composable
private fun PlanSection(
    state: HomeUiState,
    onNotSuitable: (String) -> Unit,
    onDone: (String) -> Unit,
    onDismissMarkError: () -> Unit,
    onCall: (ContactRole) -> Unit,
) {
    Text(
        stringResource(R.string.home_plan_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    val plan = state.plan
    if (plan == null) {
        Text(stringResource(R.string.home_plan_none), style = MaterialTheme.typography.bodyMedium)
        return
    }
    if (plan.noRecommendations) {
        Text(stringResource(R.string.home_no_recommendations), style = MaterialTheme.typography.bodyLarge)
    }
    plan.recommendations.forEach { rec -> RecommendationCard(rec, onNotSuitable, onDone) }
    if (state.markFailed) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_mark_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            TextButton(onClick = onDismissMarkError) { Text(stringResource(R.string.home_dismiss)) }
        }
    }

    Text(
        stringResource(R.string.home_call_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    val roleName = stringResource(roleText(plan.callRole))
    val callDescription = stringResource(R.string.home_call_description, roleName)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(roleName, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Button(
            onClick = { onCall(plan.callRole) },
            modifier = Modifier.semantics { contentDescription = callDescription },
        ) {
            Text(stringResource(R.string.home_call_button))
        }
    }

    if (plan.avoid.isNotEmpty()) {
        Text(
            stringResource(R.string.home_avoid_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        plan.avoid.forEach { item -> Text("• $item", style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun RecommendationCard(rec: HomeRecommendation, onNotSuitable: (String) -> Unit, onDone: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(rec.text, style = MaterialTheme.typography.bodyLarge)
            if (rec.done) {
                Text(stringResource(R.string.home_done_mark), style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onDone(rec.id) }, enabled = !rec.done) { Text(stringResource(R.string.home_done)) }
                OutlinedButton(onClick = { onNotSuitable(rec.id) }) { Text(stringResource(R.string.home_not_suitable)) }
            }
        }
    }
}

@StringRes
private fun statusText(status: SessionStatus): Int = when (status) {
    SessionStatus.IDLE -> R.string.home_status_idle
    SessionStatus.RUNNING -> R.string.home_status_running
    SessionStatus.PAUSED -> R.string.home_status_paused
}

@StringRes
private fun roleText(role: ContactRole): Int = when (role) {
    ContactRole.CURATOR -> R.string.home_role_curator
    ContactRole.TRUSTED_PERSON -> R.string.home_role_trusted
    ContactRole.HELPLINE -> R.string.home_role_helpline
    ContactRole.EMERGENCY -> R.string.home_role_emergency
}
