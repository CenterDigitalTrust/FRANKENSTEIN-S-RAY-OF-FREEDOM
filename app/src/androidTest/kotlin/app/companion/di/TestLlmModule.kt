package app.companion.di

import app.companion.core.consent.ConsentPolicy
import app.companion.core.llm.LlmClient
import app.companion.core.time.Clock
import app.companion.data.settings.SecretStore
import app.companion.llm.LlmClientSelector
import app.companion.llm.NetworkMonitor
import app.companion.llm.OpenAiLlmClient
import app.companion.llm.OpenAiTransport
import app.companion.state.AppState
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Управляемое тестовое окружение для [TestLlmModule]. Значения выставляются до `hiltRule.inject()`
 * (или перед вызовом [NetworkMonitor.isAvailable]).
 */
object TestLlmEnvironment {
    @Volatile var baseUrl: String = "http://127.0.0.1:1"
    @Volatile var networkOnline: Boolean = false
}

/**
 * Заменяет [LlmModule] в instrumented-тестах (29.2, 29.3): перенаправляет [OpenAiTransport]
 * на локальный `MockWebServer` и позволяет детерминированно переключать состояние сети.
 */
@Module
@TestInstallIn(
    components = [SingletonComponent::class],
    replaces = [LlmModule::class],
)
object TestLlmModule {

    @Provides
    @Singleton
    fun networkMonitor(): NetworkMonitor = NetworkMonitor { TestLlmEnvironment.networkOnline }

    @Provides
    @Singleton
    fun openAi(state: AppState, secrets: SecretStore, @ApplicationScope scope: CoroutineScope): OpenAiLlmClient =
        OpenAiLlmClient(
            apiKey = state::apiKey,
            model = { state.settings.value.openAiModel },
            onKeyInvalid = {
                scope.launch {
                    secrets.markApiKeyInvalid()
                    state.reloadApiKey()
                }
            },
            transport = OpenAiTransport(
                baseUrl = TestLlmEnvironment.baseUrl,
                apiKey = state::apiKey,
            ),
        )

    @Provides
    @Singleton
    fun selector(
        online: OpenAiLlmClient,
        state: AppState,
        network: NetworkMonitor,
        clock: Clock,
        @ApplicationScope scope: CoroutineScope,
    ): LlmClientSelector {
        val selector = LlmClientSelector(
            online = online,
            apiKey = state::apiKey,
            openAiAllowed = { startedAt -> ConsentPolicy.openAiAllowed(state.consent.value, startedAt) },
            network = network,
            clock = clock,
        )
        scope.launch { combine(state.apiKeyVersion, state.consent) { _, _ -> Unit }.collect { selector.refresh() } }
        return selector
    }

    @Provides
    fun llmClient(selector: LlmClientSelector): LlmClient = selector
}
