package app.companion.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.companion.core.escalation.ContactRole
import app.companion.core.model.Language
import app.companion.core.record.RecordId
import app.companion.ui.about.AboutScreen
import app.companion.ui.about.AboutViewModel
import app.companion.ui.audio.AudioDeviceQuestionHost
import app.companion.ui.audio.AudioDeviceQuestions
import app.companion.ui.consent.ConsentScreen
import app.companion.ui.consent.ConsentViewModel
import app.companion.ui.evening.EveningScreen
import app.companion.ui.evening.EveningViewModel
import app.companion.ui.help.HelpScreen
import app.companion.ui.help.HelpViewModel
import app.companion.ui.home.HomeEntry
import app.companion.ui.home.HomeScreen
import app.companion.ui.home.HomeViewModel
import app.companion.ui.keys.KeyUnavailableGate
import app.companion.ui.keys.KeyUnavailableViewModel
import app.companion.ui.language.LanguageScreen
import app.companion.ui.language.LanguageViewModel
import app.companion.ui.permission.AndroidPermissionStatus
import app.companion.ui.permission.PermissionRationaleScreen
import app.companion.ui.permission.PermissionViewModel
import app.companion.ui.privacy.PrivacyPolicyScreen
import app.companion.ui.records.RecordDetailScreen
import app.companion.ui.records.RecordDetailViewModel
import app.companion.ui.records.RecordsScreen
import app.companion.ui.records.RecordsViewModel
import app.companion.ui.session.SessionScreen
import app.companion.ui.session.SessionViewModel
import app.companion.ui.settings.ExactAlarmRationaleScreen
import app.companion.ui.settings.ExactAlarmRationaleViewModel
import app.companion.ui.settings.SettingsScreen
import app.companion.ui.settings.SettingsViewModel
import app.companion.ui.theme.LocalizedContent

/** Маршруты экранов. */
object Routes {
    const val LANGUAGE = "language"
    const val CONSENT = "consent"
    const val HOME = "home"
    const val PERMISSIONS = "permissions"
    const val SESSION = "session"
    const val EVENING = "evening"
    const val HELP = "help"
    const val RECORDS = "records"
    const val RECORD_ID_ARG = "recordId"
    const val RECORD_DETAIL = "records/{$RECORD_ID_ARG}"
    const val SETTINGS = "settings"
    const val EXACT_ALARM = "settings/exact-alarm"
    const val ABOUT = "about"

    /**
     * Экран_политики (25.1–25.4): открывается с экрана согласия, «О приложении» и настроек, в том числе
     * до Информированного_согласия; выбор стартового экрана его не перенаправляет.
     */
    const val PRIVACY = "privacy"

    /** «Сохранённые записи нельзя прочитать» (15.11); открывается поверх `home`. */
    const val KEY_UNAVAILABLE = "key-unavailable"

    fun recordDetail(id: RecordId): String = "records/${Uri.encode(id.value)}"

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
 * [recordsViewModelFactory] получает от `:app` Session_Store и `RecordsExport` поверх `RecordExporter`;
 * [recordDetailViewModelFactory] — Session_Store и открытый ключ подписи (`SummarySigner.publicKeyX509()`).
 * [settingsViewModelFactory] связывает `SettingsViewModel` с репозиториями настроек, `SecretStore`, согласиями,
 * `ReminderController`, остановкой Sensor_Service, удалением данных и ответами об аудиоустройствах
 * (`AudioDeviceSettings` поверх `DataStoreAudioDeviceAnswers`); [exactAlarmViewModelFactory] —
 * `ExactAlarmRationaleViewModel` с `AndroidExactAlarmAccess` и `ReminderController.replan()`.
 * [aboutViewModelFactory] передаёт `AboutViewModel` загруженную Библиотеку_сценариев и `BuildConfig.DEBUG`.
 * [audioDeviceQuestions] — общий для процесса `AudioDeviceQuestions`: вопрос о новом аудиоустройстве
 * показывается диалогом поверх текущего экрана (конфликт 8, 8.3).
 * [keyUnavailableViewModelFactory] связывает `KeyUnavailableViewModel` с пробной расшифровкой записи и удалением
 * данных: если ключ шифрования недоступен, маршрут `records` вместо списка показывает экран «Сохранённые записи
 * нельзя прочитать» (15.11). Маршрут `key-unavailable` с тем же экраном `:app` открывает поверх `home` при запуске.
 * После «Удалить все данные» граф начинается заново с выбора языка (15.6).
 * Маршрут `privacy` (Экран_политики) открывается с экрана согласия, «О приложении» и настроек и закрывается
 * `popBackStack()`: запись `consent` остаётся в стеке, поэтому `ConsentViewModel` не пересоздаётся и отметка
 * согласия и переключатели сохраняются (25.2–25.4, 24.8).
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
    recordsViewModelFactory: () -> RecordsViewModel,
    recordDetailViewModelFactory: (RecordId) -> RecordDetailViewModel,
    settingsViewModelFactory: () -> SettingsViewModel,
    exactAlarmViewModelFactory: () -> ExactAlarmRationaleViewModel,
    aboutViewModelFactory: () -> AboutViewModel,
    keyUnavailableViewModelFactory: () -> KeyUnavailableViewModel,
    onStartSession: () -> Unit,
    onCall: (ContactRole) -> Unit,
    modifier: Modifier = Modifier,
    audioDeviceQuestions: AudioDeviceQuestions? = null,
    navController: NavHostController = rememberNavController(),
) {
    var languageTag by rememberSaveable { mutableStateOf(initialLanguage?.tag) }
    val language = languageTag?.let(::Language)
    // После «Удалить все данные»: состояние первого запуска, граф заново с выбора языка (15.6).
    val restartFromLanguage = {
        languageTag = null
        navController.navigate(Routes.LANGUAGE) {
            popUpTo(navController.graph.id) { inclusive = true }
        }
    }
    val openPrivacy = { navController.navigate(Routes.PRIVACY) { launchSingleTop = true } }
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
                ConsentScreen(
                    viewModel = vm,
                    // Политика открывается поверх `consent`: согласие не фиксируется, Sensor_Service не запускается (25.2).
                    onOpenPrivacy = openPrivacy,
                    onConfirmed = {
                        navController.navigate(Routes.HOME) {
                            popUpTo(navController.graph.id) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.PRIVACY) {
                PrivacyPolicyScreen(
                    onBack = {
                        // Повторное нажатие «Назад» не должно снять со стека экран под политикой.
                        if (navController.currentDestination?.route == Routes.PRIVACY) navController.popBackStack()
                    },
                )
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
            composable(Routes.RECORDS) {
                val back = { navController.popBackStack(Routes.HOME, inclusive = false) }
                val keyVm = viewModel(key = "records-key") { keyUnavailableViewModelFactory() }
                KeyUnavailableGate(viewModel = keyVm, onBack = { back() }, onAllDataDeleted = restartFromLanguage) {
                    val vm = viewModel { recordsViewModelFactory() }
                    RecordsScreen(
                        viewModel = vm,
                        onOpen = { id -> navController.navigate(Routes.recordDetail(id)) },
                        onBack = { back() },
                    )
                }
            }
            composable(
                Routes.RECORD_DETAIL,
                arguments = listOf(navArgument(Routes.RECORD_ID_ARG) { type = NavType.StringType }),
            ) { entry ->
                val id = RecordId(entry.arguments?.getString(Routes.RECORD_ID_ARG).orEmpty())
                val vm = viewModel(key = "record-${id.value}") { recordDetailViewModelFactory(id) }
                val back = { navController.popBackStack(Routes.RECORDS, inclusive = false) }
                RecordDetailScreen(viewModel = vm, onDeleted = { back() }, onBack = { back() })
            }
            composable(Routes.SETTINGS) {
                val vm = viewModel { settingsViewModelFactory() }
                SettingsScreen(
                    viewModel = vm,
                    onLanguageApplied = { selected -> languageTag = selected.tag },
                    onOpenExactAlarmRationale = { navController.navigate(Routes.EXACT_ALARM) },
                    onOpenConsent = { navController.navigate(Routes.CONSENT) },
                    onOpenPrivacy = openPrivacy,
                    onAllDataDeleted = restartFromLanguage,
                    onBack = { navController.popBackStack(Routes.HOME, inclusive = false) },
                )
            }
            composable(Routes.KEY_UNAVAILABLE) {
                val back = { navController.popBackStack(Routes.HOME, inclusive = false) }
                val vm = viewModel { keyUnavailableViewModelFactory() }
                // Если при повторной проверке записи читаются, экран сразу возвращает на главный.
                KeyUnavailableGate(viewModel = vm, onBack = { back() }, onAllDataDeleted = restartFromLanguage) {
                    LaunchedEffect(Unit) { back() }
                }
            }
            composable(Routes.EXACT_ALARM) {
                val vm = viewModel { exactAlarmViewModelFactory() }
                ExactAlarmRationaleScreen(viewModel = vm, onDone = { navController.popBackStack() })
            }
            composable(Routes.ABOUT) {
                val vm = viewModel { aboutViewModelFactory() }
                AboutScreen(
                    viewModel = vm,
                    onOpenPrivacy = openPrivacy,
                    onBack = { navController.popBackStack(Routes.HOME, inclusive = false) },
                )
            }
        }
        // Вопрос «Это наушники или очки?» поверх любого экрана, пока приложение на переднем плане (конфликт 8).
        if (audioDeviceQuestions != null) AudioDeviceQuestionHost(audioDeviceQuestions)
    }
}
