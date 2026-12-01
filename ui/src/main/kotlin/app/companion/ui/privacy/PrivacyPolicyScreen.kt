package app.companion.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.companion.ui.R
import java.util.Locale

/**
 * Экран_политики (Требование 25): весь текст из строковых ресурсов на Выбранном_языке, без сети,
 * `WebView` и ViewModel, поэтому открывается и в режиме полёта, и до Информированного_согласия (25.1, 25.2).
 * В начале — Версия_политики и дата редакции (25.5), затем разделы [PrivacyPolicy.Section] с заголовками
 * `heading()` для TalkBack. Список прокручивается до конца. [onBack] возвращает на предыдущий экран
 * (`popBackStack()`), не пересоздавая его состояние (25.3).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val date = remember(locale) { PrivacyPolicy.formattedDate(locale) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.privacy_title), modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text(stringResource(R.string.privacy_back)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.privacy_version_line, PrivacyPolicy.VERSION, date),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            item { Text(stringResource(R.string.privacy_intro), style = MaterialTheme.typography.bodyLarge) }
            items(PrivacyPolicy.Section.entries) { section ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(section.title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(stringResource(section.body), style = MaterialTheme.typography.bodyLarge)
                }
            }
            item {
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.privacy_back))
                }
            }
        }
    }
}
