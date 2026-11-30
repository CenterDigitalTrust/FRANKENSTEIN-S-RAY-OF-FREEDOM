package app.companion.di

import android.content.Context
import app.companion.content.AppContent
import app.companion.core.consent.ConsentPolicy
import app.companion.core.escalation.CallLauncher
import app.companion.core.escalation.CuratorNotifier
import app.companion.core.escalation.EscalationManager
import app.companion.core.escalation.EscalationPolicy
import app.companion.core.escalation.SupportPhraseScheduler
import app.companion.core.record.SessionRecorder
import app.companion.core.time.Clock
import app.companion.escalation.AndroidCallLauncher
import app.companion.escalation.HelpNavigation
import app.companion.escalation.HelpNotifier
import app.companion.escalation.NoOpCuratorNotifier
import app.companion.speech.PrivateAudioRoute
import app.companion.speech.TtsVoiceOutput
import app.companion.state.AppState
import app.companion.ui.help.HelpController
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * Escalation_Manager и его Android-части (18.3–18.6, 18.8, 18.10, 18.14, конфликт 5).
 *
 * - `HelpUi` для Escalation_Manager — [HelpNotifier] поверх общего [HelpController] (тот же экземпляр получает
 *   `HelpViewModel`): уведомления помощи и открытие `HelpScreen` на переднем плане.
 * - [CallLauncher] — [AndroidCallLauncher] (`ACTION_DIAL`, номер из контактов в момент нажатия).
 * - [CuratorNotifier] — [NoOpCuratorNotifier] (`available = false`, О2): сервера для уведомления Куратора нет.
 * - Маршрут речи для фраз поддержки и голосового предложения связаться — `PrivateAudioRoute.current()` (8.3).
 */
@Module
@InstallIn(SingletonComponent::class)
object EscalationModule {

    @Provides
    @Singleton
    fun helpNavigation(): HelpNavigation = HelpNavigation()

    @Provides
    @Singleton
    fun callLauncher(@ApplicationContext context: Context, state: AppState): CallLauncher =
        AndroidCallLauncher(context) { state.contacts.value }

    @Provides
    @Singleton
    fun curatorNotifier(): CuratorNotifier = NoOpCuratorNotifier()

    @Provides
    @Singleton
    fun helpNotifier(
        @ApplicationContext context: Context,
        help: HelpController,
        navigation: HelpNavigation,
        state: AppState,
        @ApplicationScope scope: CoroutineScope,
    ): HelpNotifier = HelpNotifier(context, help, navigation, state::language, scope)

    @Provides
    @Singleton
    fun supportPhrases(
        tts: TtsVoiceOutput,
        help: HelpNotifier,
        route: PrivateAudioRoute,
        content: AppContent,
        state: AppState,
    ): SupportPhraseScheduler = SupportPhraseScheduler(
        voice = tts,
        ui = help,
        route = { route.current() },
        phrases = { content.pack(state.language())?.lists?.supportPhrases.orEmpty() },
        language = state::language,
    )

    @Provides
    @Singleton
    fun escalationManager(
        policy: EscalationPolicy,
        curator: CuratorNotifier,
        help: HelpNotifier,
        tts: TtsVoiceOutput,
        route: PrivateAudioRoute,
        calls: CallLauncher,
        recorder: SessionRecorder,
        support: SupportPhraseScheduler,
        state: AppState,
        clock: Clock,
        @ApplicationScope scope: CoroutineScope,
    ): EscalationManager = EscalationManager(
        policy = policy,
        notifier = curator,
        ui = help,
        voice = tts,
        route = { route.current() },
        calls = calls,
        recorder = recorder,
        curatorConsent = { ConsentPolicy.curatorNotifyAllowed(state.consent.value, clock.now()) },
        contacts = { state.contacts.value },
        language = state::language,
        support = support,
        clock = clock,
        scope = scope,
    )
}
