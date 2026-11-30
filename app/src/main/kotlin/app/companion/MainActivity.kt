package app.companion

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import app.companion.screens.Screens
import app.companion.screens.StartState
import app.companion.ui.navigation.CompanionNavHost
import app.companion.ui.theme.CompanionTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Единственная Activity: навигационный граф `CompanionNavHost` с фабриками ViewModel из [Screens].
 * Начальный экран выбирается по сохранённым языку и согласию: `language` при первом запуске, `consent`
 * при недействительном согласии, иначе `home` (1.1, 1.10, 19.2). Пока DataStore читается, экран пуст.
 * Защиты входа в этой версии нет (Д12, ОД7). TODO 27.4: экран «записи нельзя прочитать» при `KEY_UNAVAILABLE`.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var screens: Screens

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val start by produceState<StartState?>(initialValue = null) { value = screens.startState() }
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
                    )
                }
            }
        }
    }
}
