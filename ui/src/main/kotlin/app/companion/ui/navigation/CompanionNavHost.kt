package app.companion.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.companion.core.model.Language
import app.companion.ui.R
import app.companion.ui.consent.ConsentScreen
import app.companion.ui.consent.ConsentViewModel
import app.companion.ui.language.LanguageScreen
import app.companion.ui.language.LanguageViewModel
import app.companion.ui.theme.LocalizedContent

/** Маршруты экранов. Экраны после `home` пока заглушки, их наполняют задачи 26.2–26.8. */
object Routes {
    const val LANGUAGE = "language"
    const val CONSENT = "consent"
    const val HOME = "home"
    const val PERMISSIONS = "permissions"
    const val SESSION = "session"
    const val EVENING = "evening"
    const val HELP = "help"
    const val RECORDS = "records"
    const val SETTINGS = "settings"
    const val ABOUT = "about"

    /** Заглушки и заголовки для них. */
    internal val placeholders: List<Pair<String, Int>> = listOf(
        PERMISSIONS to R.string.screen_permissions,
        SESSION to R.string.screen_session,
        EVENING to R.string.screen_evening,
        HELP to R.string.screen_help,
        RECORDS to R.string.screen_records,
        SETTINGS to R.string.screen_settings,
        ABOUT to R.string.screen_about,
    )
}

/**
 * Навигационный граф: `language` → `consent` → `home` (19.2, 1.1).
 *
 * [startDestination] выбирает `:app`: `language` при первом запуске, `consent` при недействительном
 * согласии (`ConsentPolicy.mustShowConsentScreen`), иначе `home`.
 * Фабрики ViewModel передаются снаружи; подключение Hilt — задача 27.1.
 */
@Composable
fun CompanionNavHost(
    startDestination: String,
    initialLanguage: Language?,
    languageViewModelFactory: () -> LanguageViewModel,
    consentViewModelFactory: (Language) -> ConsentViewModel,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    var languageTag by rememberSaveable { mutableStateOf(initialLanguage?.tag) }
    val language = languageTag?.let(::Language)
    LocalizedContent(language) {
        NavHost(navController = navController, startDestination = startDestination, modifier = modifier) {
            composable(Routes.LANGUAGE) {
                val vm = viewModel { languageViewModelFactory() }
                LanguageScreen(vm) { selected ->
                    languageTag = selected.tag
                    navController.navigate(Routes.CONSENT)
                }
            }
            composable(Routes.CONSENT) {
                // Без выбранного языка сюда не попадают: `:app` начинает с `language`. EN — запасной вариант.
                val shown = language ?: Language.EN
                val vm = viewModel(key = "consent-${shown.tag}") { consentViewModelFactory(shown) }
                ConsentScreen(vm) {
                    navController.navigate(Routes.HOME) {
                        popUpTo(navController.graph.id) { inclusive = true }
                    }
                }
            }
            composable(Routes.HOME) {
                HomePlaceholder(onOpen = { route -> navController.navigate(route) })
            }
            Routes.placeholders.forEach { (route, title) ->
                composable(route) { PlaceholderScreen(title) }
            }
        }
    }
}

/** Временный главный экран со ссылками на заглушки; полноценный `HomeScreen` — задача 26.2. */
@Composable
private fun HomePlaceholder(onOpen: (String) -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.screen_home), style = MaterialTheme.typography.headlineSmall)
            Routes.placeholders.forEach { (route, title) ->
                OutlinedButton(onClick = { onOpen(route) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(title))
                }
            }
        }
    }
}

@Composable
private fun PlaceholderScreen(@StringRes title: Int) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.screen_placeholder), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
