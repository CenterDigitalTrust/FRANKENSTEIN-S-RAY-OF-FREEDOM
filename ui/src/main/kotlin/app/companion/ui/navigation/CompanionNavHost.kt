package app.companion.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.companion.core.escalation.ContactRole
import app.companion.core.model.Language
import app.companion.ui.R
import app.companion.ui.consent.ConsentScreen
import app.companion.ui.consent.ConsentViewModel
import app.companion.ui.evening.EveningScreen
import app.companion.ui.evening.EveningViewModel
import app.companion.ui.help.HelpScreen
import app.companion.ui.help.HelpViewModel
import app.companion.ui.home.HomeEntry
import app.companion.ui.home.HomeScreen
import app.companion.ui.home.HomeViewModel
import app.companion.ui.language.LanguageScreen
import app.companion.ui.language.LanguageViewModel
import app.companion.ui.permission.AndroidPermissionStatus
import app.companion.ui.permission.PermissionRationaleScreen
import app.companion.ui.permission.PermissionViewModel
import app.companion.ui.session.SessionScreen
import app.companion.ui.session.SessionViewModel
import app.companion.ui.theme.LocalizedContent

/** Маршруты экранов. Экраны записей, настроек и «О приложении» пока заглушки (26.6–26.8). */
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
        RECORDS to R.string.screen_records,
        SETTINGS to R.string.screen_settings,
        ABOUT to R.string.screen_about,
    )

    fun of(entry: HomeEntry): String = when (entry) {
        HomeEntry.SESSION -> SESSION
        HomeEntry.EVENING -> EVENING
        HomeEntry.RECORDS -> RECORDS
        HomeEntry.SETTINGS -> SETTINGS
        HomeEntry.ABOUT -> ABOUT
        HomeEntry.HELP -> HELP
    }
}

/**
 * Навигационный граф: `language` → `consent` → `home` (19.2, 1.1); `home` → `permissions` перед запуском сессии (2.1).
 *
 * [startDestination] выбирает `:app`: `language` при первом запуске, `consent` при недействительном
 * согласии (`ConsentPolicy.mustShowConsentScreen`), иначе `home`.
 * Фабрики ViewModel и действия передаются снаружи; подключение Hilt — задача 27.1.
 * [onStartSession] отправляет `ServiceActions.START` в Sensor_Service (`:ui` не зависит от `:sensors`),
 * [onCall] открывает системное приложение «Телефон» для роли контакта.
 * [sessionViewModelFactory] получает от `:app` `SessionControls`, которые отправляют `ServiceActions`.
 * [eveningViewModelFactory] собирает в `:app` автомат вечернего диалога, хранилище, подпись, голос и эскалацию.
 * [helpViewModelFactory] связывает `HelpViewModel` с общим `HelpController`, зарегистрированным в `EscalationManager`;
 * маршрут `help` открывается и из heads-up уведомления красного Уровня (конфликт 5).
 */
@Composable
fun CompanionNavHost(
    startDestination: String,
    initialLanguage: Language?,
    languageViewModelFactory: () -> LanguageViewModel,
    consentViewModelFactory: (Language) -> ConsentViewModel,
    homeViewModelFactory: () -> HomeViewModel,
    sessionViewModelFactory: () -> SessionViewModel,
    eveningViewModelFactory: () -> EveningViewModel,
    helpViewModelFactory: () -> HelpViewModel,
    onStartSession: () -> Unit,
    onCall: (ContactRole) -> Unit,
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
                val vm = viewModel { homeViewModelFactory() }
                HomeScreen(
                    viewModel = vm,
                    onStart = { navController.navigate(Routes.PERMISSIONS) },
                    onCall = onCall,
                    onOpen = { entry -> navController.navigate(Routes.of(entry)) },
                )
            }
            composable(Routes.PERMISSIONS) {
                val context = LocalContext.current
                val vm = viewModel { PermissionViewModel(AndroidPermissionStatus(context.applicationContext)) }
                PermissionRationaleScreen(
                    viewModel = vm,
                    onStartSession = {
                        onStartSession()
                        navController.popBackStack(Routes.HOME, inclusive = false)
                    },
                    onBack = { navController.popBackStack(Routes.HOME, inclusive = false) },
                )
            }
            composable(Routes.SESSION) {
                val vm = viewModel { sessionViewModelFactory() }
                SessionScreen(
                    viewModel = vm,
                    onOpenConsent = { navController.navigate(Routes.CONSENT) },
                    onBack = { navController.popBackStack(Routes.HOME, inclusive = false) },
                )
            }
            composable(Routes.EVENING) {
                val vm = viewModel { eveningViewModelFactory() }
                EveningScreen(viewModel = vm, onBack = { navController.popBackStack(Routes.HOME, inclusive = false) })
            }
            composable(Routes.HELP) {
                val vm = viewModel { helpViewModelFactory() }
                HelpScreen(viewModel = vm, onBack = { navController.popBackStack(Routes.HOME, inclusive = false) })
            }
            Routes.placeholders.forEach { (route, title) ->
                composable(route) { PlaceholderScreen(title) }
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
