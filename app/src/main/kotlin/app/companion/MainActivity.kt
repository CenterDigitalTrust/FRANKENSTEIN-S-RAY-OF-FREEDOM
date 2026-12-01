package app.companion

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.companion.core.escalation.ContactRole
import app.companion.demo.DemoOverlay
import app.companion.escalation.HelpNavigation
import app.companion.escalation.HelpRequest
import app.companion.escalation.HelpRequests
import app.companion.core.reminder.ReminderKey
import app.companion.reminder.ReminderIntents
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
 * Защиты входа в этой версии нет (Д12, ОД7).
 *
 * Ключ шифрования недоступен (15.11): при запуске [Screens.recordsUnreadableAtStart] пробует расшифровать запись.
 * Если не удалось, поверх главного экрана открывается «Сохранённые записи нельзя прочитать» с «Удалить все данные»
 * (подтверждение 15.6) и «Не сейчас». Маршрут `records` в этом случае тоже показывает это сообщение вместо списка.
 * Без подтверждения ничего не удаляется.
 *
 * Экран помощи (конфликт 5): маршрут `help` открывается по запросу [HelpNavigation] на красном Уровне, только пока
 * Activity на переднем плане, и по нажатию на уведомление помощи. Кнопка_звонка уведомления приходит сюда
 * явным Intent: после открытия экрана помощи нажатие передаётся в [Screens.dialFromHelpNotification].
 * Номер набирается, когда Activity уже на экране, поэтому «Телефон» открывается поверх экрана помощи.
 *
 * Вечернее_напоминание (12.1, конфликт 6): «Начать» и нажатие на уведомление приходят сюда явным Intent
 * `ReminderIntents.ACTION_START` и открывают экран вечернего диалога, если язык выбран и согласие действует.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var screens: Screens

    @Inject lateinit var helpNavigation: HelpNavigation

    /** Открыть экран помощи при следующем кадре навигации. */
    private var pendingHelp by mutableStateOf(false)

    /** Кнопка_звонка из уведомления помощи, ещё не переданная Escalation_Manager. */
    private var pendingCall by mutableStateOf<ContactRole?>(null)

    /** «Начать» или нажатие на Вечернее_напоминание, ещё не обработанное навигацией (12.1). */
    private var pendingEvening by mutableStateOf<ReminderKey?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // После поворота экрана или из «Недавних» прежний запрос не повторяется.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            handleHelpIntent(intent)
        }
        setContent {
            val start by produceState<StartState?>(initialValue = null) { value = screens.startState() }
            val navController = rememberNavController()
            var keyChecked by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                helpNavigation.requests.collect {
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) pendingHelp = true
                }
            }
            CompanionTheme {
                start?.let { state ->
                    Box(modifier = Modifier.fillMaxSize()) {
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
                            keyUnavailableViewModelFactory = screens::keyUnavailable,
                            onStartSession = screens::startSession,
                            onCall = screens::dial,
                            audioDeviceQuestions = screens.audioQuestions,
                            navController = navController,
                        )
                        // Отладочная панель демо (задача 29.1): в debug кнопка «Демо» на главном экране, в release пусто.
                        val route = navController.currentBackStackEntryAsState().value?.destination?.route
                        DemoOverlay(onHome = route == Routes.HOME)
                    }
                    LaunchedEffect(Unit) {
                        // Проверка 15.11 один раз за запуск Activity; после поворота экрана не повторяется.
                        if (keyChecked) return@LaunchedEffect
                        keyChecked = true
                        // Экран помощи и вечерний диалог важнее: сообщение открывается только поверх главного экрана.
                        if (screens.recordsUnreadableAtStart(state) && navController.currentDestination?.route == Routes.HOME) {
                            navController.navigate(Routes.KEY_UNAVAILABLE) { launchSingleTop = true }
                        }
                    }
                    LaunchedEffect(pendingEvening) {
                        val key = pendingEvening ?: return@LaunchedEffect
                        // Экран помощи важнее: вечерний диалог не открывается поверх него, напоминание остаётся.
                        if (navController.currentDestination?.route != Routes.HELP && screens.onReminderStart(key)) {
                            navController.navigate(Routes.EVENING) { launchSingleTop = true }
                        }
                        // Сброс после навигации: смена ключа перезапускает эффект и отменила бы его раньше.
                        pendingEvening = null
                    }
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
        ReminderIntents.startKey(
            action = intent?.action,
            day = intent?.getStringExtra(ReminderIntents.EXTRA_DAY),
            ordinal = intent?.getIntExtra(ReminderIntents.EXTRA_ORDINAL, 0) ?: 0,
        )?.let {
            pendingEvening = it
            return
        }
        when (val request = HelpRequests.parse(intent?.action, intent?.getStringExtra(HelpRequests.EXTRA_ROLE))) {
            HelpRequest.Open -> pendingHelp = true
            is HelpRequest.Call -> pendingCall = request.role
            // «Мне лучше» приходит в HelpActionReceiver, не сюда.
            HelpRequest.FeelsBetter, null -> Unit
        }
    }
}
