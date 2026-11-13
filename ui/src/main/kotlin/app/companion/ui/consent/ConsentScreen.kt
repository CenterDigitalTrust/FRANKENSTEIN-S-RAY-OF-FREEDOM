package app.companion.ui.consent

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.ui.R

/** Шесть разделов экрана согласия в порядке 1.1. */
internal val ConsentSections: List<Pair<Int, Int>> = listOf(
    R.string.consent_section_sensors_title to R.string.consent_section_sensors_body,
    R.string.consent_section_processed_title to R.string.consent_section_processed_body,
    R.string.consent_section_stored_title to R.string.consent_section_stored_body,
    R.string.consent_section_openai_title to R.string.consent_section_openai_body,
    R.string.consent_section_red_title to R.string.consent_section_red_body,
    R.string.consent_section_rights_title to R.string.consent_section_rights_body,
)

@Composable
fun ConsentScreen(viewModel: ConsentViewModel, onConfirmed: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ConsentContent(
        state = state,
        onCheckedChange = viewModel::onCheckedChange,
        onOpenAiChange = viewModel::onOpenAiChange,
        onCuratorNotifyChange = viewModel::onCuratorNotifyChange,
        onConfirm = { viewModel.onConfirm(onConfirmed) },
    )
}

@Composable
fun ConsentContent(
    state: ConsentUiState,
    onCheckedChange: (Boolean) -> Unit,
    onOpenAiChange: (Boolean) -> Unit,
    onCuratorNotifyChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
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
                stringResource(R.string.consent_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.consent_intro), style = MaterialTheme.typography.bodyMedium)

            ConsentSections.forEach { (title, body) -> Section(title, body) }

            Card(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.consent_not_lawyer),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }

            HorizontalDivider()
            Text(
                stringResource(R.string.consent_optional_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            ToggleRow(
                title = R.string.consent_toggle_openai,
                description = R.string.consent_toggle_openai_desc,
                checked = state.openAi,
                onChange = onOpenAiChange,
            )
            ToggleRow(
                title = R.string.consent_toggle_curator,
                description = R.string.consent_toggle_curator_desc,
                checked = state.curatorNotify,
                onChange = onCuratorNotifyChange,
            )
            Text(stringResource(R.string.consent_optional_note), style = MaterialTheme.typography.bodyMedium)

            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = state.checked, role = Role.Checkbox, onValueChange = onCheckedChange),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = state.checked, onCheckedChange = null)
                Text(
                    stringResource(R.string.consent_checkbox),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            if (state.saveFailed) {
                Text(
                    stringResource(R.string.consent_save_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(onClick = onConfirm, enabled = state.confirmEnabled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.consent_confirm))
            }
        }
    }
}

@Composable
private fun Section(@StringRes title: Int, @StringRes body: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ToggleRow(
    @StringRes title: Int,
    @StringRes description: Int,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(description), style = MaterialTheme.typography.bodyMedium)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
