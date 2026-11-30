package app.companion

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.rememberNavController
import app.companion.core.escalation.ContactRole
import app.companion.escalation.HelpNavigation
import app.companion.escalation.HelpRequest
import app.companion.escalation.HelpRequests
import app.companion.screens.Screens
import app.companion.screens.StartState
import app.companion.ui.navigation.CompanionNavHost
import app.companion.ui.navigation.Routes
import app.companion.ui.theme.CompanionTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Единственная Activity: навигационный граф `CompanionNavHost` с фабриками ViewModel из [Screens].
 * Начальный экран выбирается по сохранённым языку и согласию: `language` при первом запуске, `consent`
 * при недействительном согласии, иначе `home` (1.1, 1.10, 19.2). Пока DataStore читается, экран пуст.
 * Защиты входа в этой версии нет (Д12, ОД7). TODO 27.4: экран «записи нельзя прочитать» при `KEY_UNAVAILABLE`.
 *
 * Экран помощи (конфликт 5): маршрут `help` открывается по запросу [HelpNavigation] на красном Уровне, только пока
 * Activity на переднем плане, и по нажатию на уведомление помощи. Кнопка_звонка уведомления приходит сюда
 * явным Intent: после открытия экрана помощи нажатие передаётся в [Screens.dialFromHelpNotification].
 * Номер набирается, когда Activity уже на экране, поэтому «Телефон» открывается поверх экрана помощи.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var screens: Screens

    @Inject lateinit var helpNavigation: HelpNavigation

    /** Открыть экран помощи при следующем кадре навигации. */
    private var pendingHelp by mutableStateOf(false)

    /** Кнопка_звонка из уведомления помощи, ещё не переданная Escalation_Manager. */
    private var pendingCall by mutableStateOf<ContactRole?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // После поворота экрана или из «Недавних» прежний запрос не повторяется.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            handleHelpIntent(intent)
        }
        setContent {
            val start by produceState<StartState?>(initialValue = null) { value = screens.startState() }
            val navController = rememberNavController()
            LaunchedEffect(Unit) {
                helpNavigation.requests.collect {
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) pendingHelp = true
                }
            }
            CompanionTheme {
                start?.let { state ->
                    CompanionNavHost(
                        startDestination = state.route,
                        initialLanguage = state.language,
                        languageViewModelFactory = screens::language,
                        consentViewModelFactory = screens::consent,
                        homeViewModelFactory = screens::home,
                        sessionViewModelFactory = screens::session,
                        eveningViewModelFactory = screens::evening,
                        helpViewModelFactory = screens::help,
                        recordsViewModelFactory = screens::records,
                        recordDetailViewModelFactory = screens::recordDetail,
                        settingsViewModelFactory = screens::settings,
                        exactAlarmViewModelFactory = screens::exactAlarm,
                        aboutViewModelFactory = screens::about,
                        onStartSession = screens::startSession,
                        onCall = screens::dial,
                        audioDeviceQuestions = screens.audioQuestions,
                        navController = navController,
                    )
                    LaunchedEffect(pendingHelp, pendingCall) {
                        if (!pendingHelp && pendingCall == null) return@LaunchedEffect
                        if (navController.currentDestination?.route != Routes.HELP) {
                            navController.navigate(Routes.HELP) { launchSingleTop = true }
                        }
                        pendingHelp = false
                        pendingCall?.let { role ->
                            pendingCall = null
                            screens.dialFromHelpNotification(role)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleHelpIntent(intent)
    }

    private fun handleHelpIntent(intent: Intent?) {
        when (val request = HelpRequests.parse(intent?.action, intent?.getStringExtra(HelpRequests.EXTRA_ROLE))) {
            HelpRequest.Open -> pendingHelp = true
            is HelpRequest.Call -> pendingCall = request.role
            // «Мне лучше» приходит в HelpActionReceiver, не сюда.
            HelpRequest.FeelsBetter, null -> Unit
        }
    }
}
