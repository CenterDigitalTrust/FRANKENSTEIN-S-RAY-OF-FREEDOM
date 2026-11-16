package app.companion.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.companion.core.crypto.RecordCipher
import app.companion.core.crypto.Sealed
import app.companion.core.escalation.ContactRole
import app.companion.core.settings.ApiKeyMasker
import app.companion.data.crypto.KeystoreAesCipher
import app.companion.data.crypto.KeystoreKeys
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Состояние API_ключа для настроек (design.md): нет, есть, отклонён OpenAI как недействительный (16.9). */
enum class ApiKeyState { ABSENT, PRESENT, INVALID }

/** Номера, заданные Пользователем в настройках. [toString] номеров не раскрывает. */
data class UserContacts(val curator: String?, val trustedPerson: String?) {
    override fun toString(): String =
        "UserContacts(curator=${if (curator != null) "set" else "none"}, " +
            "trustedPerson=${if (trustedPerson != null) "set" else "none"})"

    companion object {
        val NONE = UserContacts(null, null)
    }
}

/**
 * Секреты: API_ключ (16.2) и номера Куратора и Доверенного_лица. Хранятся в DataStore как Base64 от
 * AES-GCM шифротекста ([cipher]); на устройстве это отдельный ключ Android Keystore [SECRETS_AES_ALIAS].
 *
 * Значения не пишутся в журналы и не входят в `Settings`, Записи и экспорт. Наружу API_ключ показывается
 * только маской с последними 4 символами (16.3). Значение, которое не удаётся расшифровать, считается
 * отсутствующим. Операции записи возвращают `false`, если сохранить не удалось.
 */
class SecretStore(
    private val store: DataStore<Preferences>,
    private val cipher: RecordCipher,
    private val deleteKey: () -> Boolean = { true },
) {

    private val data: Flow<Preferences> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    /** Есть ли сохранённый API_ключ. Без расшифровки. */
    val hasApiKey: Flow<Boolean> = data.map { it[API_KEY] != null }.distinctUntilChanged()

    val apiKeyState: Flow<ApiKeyState> = data.map { p ->
        when {
            p[API_KEY] == null -> ApiKeyState.ABSENT
            p[API_KEY_INVALID] == true -> ApiKeyState.INVALID
            else -> ApiKeyState.PRESENT
        }
    }.distinctUntilChanged()

    /** Маска API_ключа для экрана настроек: «••••» + последние 4 символа; пустая строка, если ключа нет. */
    val maskedApiKey: Flow<String> = data.map { ApiKeyMasker.mask(open(it[API_KEY]).orEmpty()) }.distinctUntilChanged()

    val contacts: Flow<UserContacts> = data.map {
        UserContacts(curator = open(it[CURATOR]), trustedPerson = open(it[TRUSTED_PERSON]))
    }.distinctUntilChanged()

    suspend fun hasApiKey(): Boolean = hasApiKey.first()

    /** API_ключ для LLM_Client; null, если не задан или не расшифровывается. */
    suspend fun apiKey(): String? = open(data.first()[API_KEY])

    /** Сохраняет API_ключ из ввода Пользователя; пустой ввод удаляет ключ. Сбрасывает отметку «недействителен». */
    suspend fun setApiKey(key: String): Boolean {
        val value = key.trim()
        return write {
            if (value.isEmpty()) it.remove(API_KEY) else it[API_KEY] = seal(value)
            it.remove(API_KEY_INVALID)
        }
    }

    /** OpenAI отклонил API_ключ (16.9): работа в Базовом_режиме до замены ключа. */
    suspend fun markApiKeyInvalid(): Boolean = write { if (it.contains(API_KEY)) it[API_KEY_INVALID] = true }

    suspend fun contact(role: ContactRole): String? = open(data.first()[keyFor(role)])

    /** Номер Куратора или Доверенного_лица; null или пустая строка удаляют номер. */
    suspend fun setContact(role: ContactRole, number: String?): Boolean {
        val key = keyFor(role)
        val value = number?.trim().orEmpty()
        return write { if (value.isEmpty()) it.remove(key) else it[key] = seal(value) }
    }

    /** Удаляет все секреты и ключ шифрования секретов («Удалить все данные», 15.6). */
    suspend fun clear(): Boolean {
        val removed = write { prefs -> ALL_KEYS.forEach { prefs.remove(it) } }
        val keyDeleted = try {
            deleteKey()
        } catch (e: Exception) {
            false
        }
        return removed && keyDeleted
    }

    private fun keyFor(role: ContactRole): Preferences.Key<String> = when (role) {
        ContactRole.CURATOR -> CURATOR
        ContactRole.TRUSTED_PERSON -> TRUSTED_PERSON
        // Линия помощи и экстренные службы задаются только Конфигурацией_контактов_помощи (18.12).
        ContactRole.HELPLINE, ContactRole.EMERGENCY ->
            throw IllegalArgumentException("$role is not user-editable")
    }

    private suspend fun write(block: (MutablePreferences) -> Unit): Boolean = try {
        store.edit { block(it) }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun seal(value: String): String =
        Base64.getEncoder().encodeToString(cipher.encrypt(value.toByteArray(Charsets.UTF_8)).bytes)

    private fun open(stored: String?): String? {
        if (stored.isNullOrEmpty()) return null
        return try {
            String(cipher.decrypt(Sealed(Base64.getDecoder().decode(stored))), Charsets.UTF_8)
                .takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Изменённые данные, другой или удалённый ключ: значение недоступно. Текст ошибки не пишем.
            null
        }
    }

    companion object {
        /** Отдельный AES-ключ Keystore для секретов; ключ Записей — `companion_records_aes`. */
        const val SECRETS_AES_ALIAS = "companion_secrets_aes"

        private val API_KEY = stringPreferencesKey("secret_api_key")
        private val API_KEY_INVALID = booleanPreferencesKey("secret_api_key_invalid")
        private val CURATOR = stringPreferencesKey("secret_curator_phone")
        private val TRUSTED_PERSON = stringPreferencesKey("secret_trusted_person_phone")
        private val ALL_KEYS: List<Preferences.Key<*>> = listOf(API_KEY, API_KEY_INVALID, CURATOR, TRUSTED_PERSON)

        /** Секреты с ключом [SECRETS_AES_ALIAS] из Android Keystore. */
        fun withKeystore(store: DataStore<Preferences>): SecretStore {
            val keys = KeystoreKeys(recordsAlias = SECRETS_AES_ALIAS)
            return SecretStore(store, KeystoreAesCipher(keys), keys::deleteRecordsKey)
        }
    }
}
