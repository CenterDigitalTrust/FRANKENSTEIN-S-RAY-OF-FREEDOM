package app.companion.ui.language

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import app.companion.core.model.Language
import app.companion.ui.R
import app.companion.ui.branding.CompanionLogo
import java.util.Locale

@Composable
fun LanguageScreen(viewModel: LanguageViewModel, onDone: (Language) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LanguageContent(
        state = state,
        onSelect = viewModel::onSelect,
        onContinue = { viewModel.onContinue(onDone) },
    )
}

@Composable
fun LanguageContent(state: LanguageUiState, onSelect: (Language) -> Unit, onContinue: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CompanionLogo(Modifier.align(Alignment.CenterHorizontally))
            Text(
                stringResource(R.string.language_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.language_hint), style = MaterialTheme.typography.bodyMedium)
            Column(Modifier.selectableGroup()) {
                state.available.forEach { language ->
                    val selected = language == state.selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(language) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Text(
                            text = languageName(language),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (state.saveFailed) {
                Text(
                    stringResource(R.string.language_save_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(onClick = onContinue, enabled = state.canContinue, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_continue))
            }
        }
    }
}

/** Название языка на нём самом, чтобы человек узнал свой язык независимо от текущего интерфейса. */
@Composable
internal fun languageName(language: Language): String = when (language) {
    Language.UK -> stringResource(R.string.language_name_uk)
    Language.RU -> stringResource(R.string.language_name_ru)
    Language.EN -> stringResource(R.string.language_name_en)
    else -> Locale.forLanguageTag(language.tag).let { it.getDisplayName(it) }
}
