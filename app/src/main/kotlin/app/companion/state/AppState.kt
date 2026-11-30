package app.companion.state

import app.companion.content.AppContent
import app.companion.core.consent.ConsentState
import app.companion.core.escalation.HelpContacts
import app.companion.core.filter.PhoneNumberScanner
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.data.settings.ApiKeyState
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.SecretStore
import app.companion.data.settings.Settings
import app.companion.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Последние значения настроек, согласий, контактов и API_ключа для синхронных потребителей
 * (Voice_Output, LLM_Client, Response_Filter, Sensor_Service). Пока DataStore не прочитан, действуют
 * безопасные значения: согласия выключены, ключа нет (Базовый_режим, 16.4), номеров Куратора и
 * Доверенного_лица нет.
 *
 * API_ключ хранится только здесь, в памяти, и только пока он задан и не отмечен недействительным (16.9).
 * Он не пишется в журналы и не попадает в [toString].
 */
class AppState(
    settingsRepository: SettingsRepository,
    consentRepository: ConsentRepository,
    private val secrets: SecretStore,
    private val content: AppContent,
    private val scope: CoroutineScope,
) {
    val settings: StateFlow<Settings> = settingsRepository.settings.stateIn(scope, SharingStarted.Eagerly, Settings.Default)

    val consent: StateFlow<ConsentState> = consentRepository.state.stateIn(scope, SharingStarted.Eagerly, ConsentState.Initial)

    /** Контакты помощи: номера Пользователя из [SecretStore] и Конфигурация_контактов_помощи (18.12). */
    val contacts: StateFlow<HelpContacts> = secrets.contacts
        .map { content.helpContacts.toContacts(it.curator, it.trustedPerson) }
        .stateIn(scope, SharingStarted.Eagerly, content.helpContacts.toContacts(null, null))

    private val key = MutableStateFlow<String?>(null)
    private val keyVersion = MutableStateFlow(0)

    /** Растёт при каждом перечитывании API_ключа; значение ключа наружу не отдаётся. */
    val apiKeyVersion: StateFlow<Int> = keyVersion.asStateFlow()

    init {
        scope.launch { secrets.apiKeyState.collect { reloadApiKey() } }
    }

    /** API_ключ для LLM_Client или null (нет ключа, не расшифровывается, отклонён OpenAI). */
    fun apiKey(): String? = key.value

    /** Перечитывает ключ из [SecretStore]; вызывается и после сохранения ключа в настройках. */
    suspend fun reloadApiKey() {
        val value = try {
            if (secrets.apiKeyState.first() == ApiKeyState.PRESENT) secrets.apiKey() else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        key.value = value
        keyVersion.value = keyVersion.value + 1
    }

    /** Выбранный_язык; до выбора — английский как запасной вариант для служебных текстов. */
    fun language(): Language = settings.value.language ?: Language.EN

    /** Контекст диалога для Выбранного_языка и формы обращения. Языковой набор обязателен. */
    fun dialogueContext(): DialogueContext {
        val language = language()
        val pack = checkNotNull(content.pack(language)) { "no language packs loaded" }
        return DialogueContext(pack.language, settings.value.addressForm, pack)
    }

    /** Нормализованные номера, которые Response_Filter пропускает в текстах: линия помощи, экстренные службы, Куратор, Доверенное_лицо. */
    fun allowedPhones(): Set<String> = allowedPhones(contacts.value)

    override fun toString(): String = "AppState"

    companion object {
        fun allowedPhones(contacts: HelpContacts): Set<String> =
            listOfNotNull(contacts.curator, contacts.trustedPerson, contacts.helpline?.number, contacts.emergency?.number)
                .map { PhoneNumberScanner.normalize(it) }
                .filter { it.isNotEmpty() }
                .toSet()
    }
}
