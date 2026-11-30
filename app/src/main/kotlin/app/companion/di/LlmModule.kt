package app.companion.di

import android.content.Context
import app.companion.core.consent.ConsentPolicy
import app.companion.core.llm.LlmClient
import app.companion.core.time.Clock
import app.companion.data.settings.SecretStore
import app.companion.llm.AndroidNetworkMonitor
import app.companion.llm.LlmClientSelector
import app.companion.llm.NetworkMonitor
import app.companion.llm.OpenAiLlmClient
import app.companion.state.AppState
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * LLM_Client (16). [LlmClientSelector] выбирает `OpenAiLlmClient` только при заданном API_ключе, действующем
 * Согласии_на_OpenAI и доступной сети; иначе `DisabledLlmClient` без сетевого запроса (16.4). Пока DataStore
 * не прочитан, ключа нет и согласие выключено, поэтому по умолчанию работает `DisabledLlmClient`.
 *
 * API_ключ берётся только из `SecretStore` во время работы (16.2); в коде, BuildConfig и ресурсах его нет.
 * Модель — из настроек, по умолчанию `gpt-4o-mini`; запросы идут с `store: false` (ОД4).
 */
@Module
@InstallIn(SingletonComponent::class)
object LlmModule {

    @Provides
    @Singleton
    fun networkMonitor(@ApplicationContext context: Context): NetworkMonitor = AndroidNetworkMonitor(context)

    /** HTTP 401: ключ отмечается недействительным, дальше Базовый_режим до замены ключа (16.9). */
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
        // Статус «базовый режим» в настройках пересчитывается при смене ключа и согласия (16.4).
        scope.launch { combine(state.apiKeyVersion, state.consent) { _, _ -> Unit }.collect { selector.refresh() } }
        return selector
    }

    @Provides
    fun llmClient(selector: LlmClientSelector): LlmClient = selector
}
