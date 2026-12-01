package app.companion.ui.about

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.ui.R
import app.companion.ui.branding.CompanionLogo

/**
 * «О приложении»: логотип вверху экрана (24.3), блок «Разработка» с Реквизитами_разработчика (24.6, 24.7),
 * кнопка «Политика конфиденциальности» ([onOpenPrivacy], 24.8), статус проверки Библиотеки_сценариев
 * и предупреждение о черновике (22.3), «ИИ-агент не юрист» тем же текстом, что и в согласии (22.4).
 * В отладочной сборке — ошибки загрузки.
 */
@Composable
fun AboutScreen(viewModel: AboutViewModel, onOpenPrivacy: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AboutContent(state = state, onOpenPrivacy = onOpenPrivacy, onBack = onBack)
}

@Composable
fun AboutContent(state: AboutUiState, onOpenPrivacy: () -> Unit, onBack: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CompanionLogo(Modifier.align(Alignment.CenterHorizontally))
            Text(
                stringResource(R.string.screen_about),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )

            DeveloperSection()
            OutlinedButton(onClick = onOpenPrivacy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_privacy_button))
            }

            SectionTitle(R.string.about_library_title)
            Text(stringResource(R.string.about_library_total, state.totalCount), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.about_library_draft, state.draftCount), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.about_library_reviewed, state.reviewedCount), style = MaterialTheme.typography.bodyLarge)
            Card(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.about_draft_warning),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(16.dp),
                )
            }

            SectionTitle(R.string.about_agent_title)
            Text(stringResource(R.string.consent_not_lawyer), style = MaterialTheme.typography.bodyLarge)

            if (state.showDebug) {
                SectionTitle(R.string.about_debug_title)
                if (state.usedBuiltIn) {
                    Text(stringResource(R.string.about_debug_builtin), style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    stringResource(R.string.about_debug_errors, state.loadErrors.size),
                    style = MaterialTheme.typography.bodyMedium,
                )
                state.loadErrors.forEach { error ->
                    Text(error, style = MaterialTheme.typography.bodySmall)
                }
            }

            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.permission_back_home))
            }
        }
    }
}

/**
 * Блок «Разработка» с Реквизитами_разработчика (24.6, 24.7). Названия, номера и адрес берутся из
 * непереводимых строк `developer_*`, поэтому на всех языках они одинаковые. Текст можно выделить
 * и скопировать (например, адрес для письма); отдельного действия `mailto:` нет.
 */
@Composable
private fun DeveloperSection() {
    SectionTitle(R.string.about_developer_title)
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(
                    R.string.about_developer_text,
                    stringResource(R.string.developer_org),
                    stringResource(R.string.developer_trademark),
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(stringResource(R.string.about_edrpou, stringResource(R.string.developer_edrpou)), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.about_duns, stringResource(R.string.developer_duns)), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.about_contact, stringResource(R.string.developer_email)), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun SectionTitle(@StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
}
