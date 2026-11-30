package app.companion.ui.help

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.getValue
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
import app.companion.ui.R

/**
 * Экран помощи (18.3, 18.4, 18.6, 18.8, 18.11, 18.14). Фраза поддержки, не прозвучавшая в Приватный_аудиовывод,
 * и текст предложения связаться приходят из `:core` готовыми (из `lang/<язык>.json`, после Response_Filter) и
 * показываются только текстом; экран сам ничего не произносит. Открывается из heads-up уведомления, сразу при красном Уровне,
 * если приложение на переднем плане (конфликт 5), и с главного экрана. [onBack] ведёт на главный экран.
 */
@Composable
fun HelpScreen(viewModel: HelpViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    HelpContent(
        state = state,
        onCall = viewModel::onCall,
        onFeelsBetter = viewModel::onFeelsBetter,
        onBack = {
            viewModel.onClose()
            onBack()
        },
    )
}

@Composable
fun HelpContent(
    state: HelpUiState,
    onCall: (ContactRole) -> Unit,
    onFeelsBetter: () -> Unit,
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
                stringResource(R.string.screen_help),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            // Текст предложения от Escalation_Manager заменяет общую строку оранжевого Уровня, чтобы не повторять её.
            val offerText = state.offerText.takeIf { state.mode == HelpMode.ORANGE_OFFER }
            if (offerText == null) {
                Text(
                    stringResource(supportLine(state)),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            state.supportPhrase?.takeIf { state.mode == HelpMode.RED_HELP }?.let { SupportPhraseCard(it) }

            when (state.curator) {
                CuratorLine.NOT_NOTIFIED -> Card(Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.help_curator_not_notified),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                CuratorLine.SENT -> Text(
                    stringResource(R.string.help_curator_notified),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                CuratorLine.NONE -> Unit
            }

            if (state.buttons.isEmpty()) {
                Text(stringResource(R.string.help_no_contacts), style = MaterialTheme.typography.bodyLarge)
            }
            // На оранжевом Уровне текст предложения стоит прямо над Кнопкой_звонка «Куратор» (18.3).
            if (offerText != null) {
                Text(
                    offerText,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            state.buttons.forEach { role -> CallButton(role, onCall) }

            if (state.showFeelsBetter && !state.feelsBetter) {
                OutlinedButton(
                    onClick = onFeelsBetter,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Text(stringResource(R.string.help_feel_better), style = MaterialTheme.typography.titleMedium)
                }
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_back_home))
            }
        }
    }
}

@Composable
private fun CallButton(role: ContactRole, onCall: (ContactRole) -> Unit) {
    val name = stringResource(roleText(role))
    val description = stringResource(R.string.home_call_description, name)
    Button(
        onClick = { onCall(role) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .semantics { contentDescription = description },
    ) {
        Text(name, style = MaterialTheme.typography.titleLarge)
    }
}

/**
 * Фраза поддержки красного Уровня текстом, без звука (18.14, Д10). Живая область: программа чтения с экрана
 * объявляет каждую новую фразу.
 */
@Composable
private fun SupportPhraseCard(text: String) {
    Card(Modifier.fillMaxWidth()) {
        Text(
            text,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@StringRes
private fun supportLine(state: HelpUiState): Int = when {
    state.feelsBetter -> R.string.help_support_better
    state.mode == HelpMode.RED_HELP -> R.string.help_support_red
    state.mode == HelpMode.ORANGE_OFFER -> R.string.help_support_orange
    else -> R.string.help_support_manual
}

@StringRes
private fun roleText(role: ContactRole): Int = when (role) {
    ContactRole.CURATOR -> R.string.home_role_curator
    ContactRole.TRUSTED_PERSON -> R.string.home_role_trusted
    ContactRole.HELPLINE -> R.string.home_role_helpline
    ContactRole.EMERGENCY -> R.string.home_role_emergency
}
