package app.companion.di

import android.content.Context
import app.companion.content.AppContent
import app.companion.content.AssetContentFiles
import app.companion.content.ContentFiles
import app.companion.core.escalation.EscalationPolicy
import app.companion.core.evening.AgendaCollector
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.record.SessionRecorder
import app.companion.core.record.SessionStore
import app.companion.core.risk.PromptRateLimiter
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.scenario.ScenarioLibrary
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.SignWindow
import app.companion.core.time.Clock
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.SecretStore
import app.companion.data.settings.SettingsRepository
import app.companion.state.AppState
import app.companion.ui.help.HelpController
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Доменная логика `:core`: контент, Response_Filter, Risk_Agent и его части, Session_Recorder Активной_сессии.
 * Всё в одном экземпляре на процесс.
 */
@Module
@InstallIn(SingletonComponent::class)
object CoreModule {

    @Provides
    @Singleton
    fun clock(): Clock = Clock.System

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun contentFiles(@ApplicationContext context: Context): ContentFiles = AssetContentFiles(context.assets)

    /** Контент читается один раз при первом обращении; при нечитаемых assets — `BuiltInLibrary` (9.10). */
    @Provides
    @Singleton
    fun content(files: ContentFiles): AppContent = AppContent.load(files)

    @Provides
    fun library(content: AppContent): ScenarioLibrary = content.library

    @Provides
    @Singleton
    fun appState(
        settings: SettingsRepository,
        consent: ConsentRepository,
        secrets: SecretStore,
        content: AppContent,
        @ApplicationScope scope: CoroutineScope,
    ): AppState = AppState(settings, consent, secrets, content, scope)

    /** Окно Признаков общее для Sensor_Service и Risk_Agent (RiskAgent получает тот же экземпляр). */
    @Provides
    @Singleton
    fun signWindow(clock: Clock): SignWindow = SignWindow(clock = clock)

    @Provides
    @Singleton
    fun keywordSigns(content: AppContent): KeywordSignSource = KeywordSignSource(content.signConfig)

    @Provides
    @Singleton
    fun dangerSignals(content: AppContent): DangerSignalDetector = DangerSignalDetector(content.packs)

    @Provides
    @Singleton
    fun scenarioMatcher(library: ScenarioLibrary): ScenarioMatcher = ScenarioMatcher(library)

    @Provides
    @Singleton
    fun formatChecker(content: AppContent): FormatChecker = FormatChecker(content.packs)

    /** Пропускает номера линии помощи, экстренных служб, Куратора и Доверенного_лица; остальные номера заменяются. */
    @Provides
    @Singleton
    fun responseFilter(content: AppContent, state: AppState): ResponseFilter =
        ResponseFilter(content.packs, HeuristicLanguageDetector(content.packs), allowedPhones = state::allowedPhones)

    @Provides
    @Singleton
    fun requestBuilder(content: AppContent): LlmRequestBuilder = LlmRequestBuilder(content.packs)

    @Provides
    @Singleton
    fun rateLimiter(): PromptRateLimiter = PromptRateLimiter()

    @Provides
    @Singleton
    fun escalationPolicy(): EscalationPolicy = EscalationPolicy()

    /** Запись Активной_сессии: один экземпляр для Sensor_Service, Risk_Agent и Escalation_Manager. */
    @Provides
    @Singleton
    fun sessionRecorder(store: SessionStore, clock: Clock): SessionRecorder = SessionRecorder(store, clock)

    @Provides
    @Singleton
    fun agenda(recorder: SessionRecorder): AgendaCollector = AgendaCollector(recorder)

    /** Один `HelpController` на процесс: его получают Escalation_Manager и `HelpViewModel`. */
    @Provides
    @Singleton
    fun helpController(): HelpController = HelpController()
}
