package app.companion.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.companion.core.consent.ConsentState
import app.companion.core.consent.InformedConsent
import app.companion.core.consent.ToggleConsent
import app.companion.core.model.Language
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Хранение [ConsentState] в DataStore как JSON (Требование 1).
 *
 * Все операции записи возвращают `false`, если сохранить не удалось; тогда в хранилище остаётся прежнее
 * состояние, и согласие считается не полученным (1.6). Нечитаемое состояние читается как [ConsentState.Initial].
 * Время ставится по [clock] с точностью до секунды и часовым поясом (1.5, 1.13).
 */
class ConsentRepository(
    private val store: DataStore<Preferences>,
    private val clock: Clock = Clock.System,
) {

    val state: Flow<ConsentState> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decode(it[CONSENT]) }
        .distinctUntilChanged()

    suspend fun current(): ConsentState = state.first()

    /**
     * Подтверждение Информированного_согласия с экрана согласия (1.5) вместе с двумя переключателями (1.13).
     * Форма совпадает с `ConsentSink.confirm(ConsentDecision)` из `:ui`; адаптер — в `:app`.
     * Снимает отметку отзыва. Время переключателя меняется, только если изменилось его значение.
     */
    suspend fun confirm(textVersion: String, language: Language, openAi: Boolean, curatorNotify: Boolean): Boolean {
        require(textVersion.isNotBlank()) { "textVersion must not be blank" }
        return update { current, now ->
            current.copy(
                informed = InformedConsent(at = now, textVersion = textVersion, language = language),
                openAi = toggled(current.openAi, openAi, now),
                curatorNotify = toggled(current.curatorNotify, curatorNotify, now),
                revoked = false,
            )
        }
    }

    /** Согласие_на_OpenAI: новое значение с моментом изменения (1.13). */
    suspend fun setOpenAi(enabled: Boolean): Boolean =
        update { current, now -> current.copy(openAi = toggled(current.openAi, enabled, now)) }

    /** Согласие_на_уведомление_куратора: новое значение с моментом изменения (1.12, 1.13). */
    suspend fun setCuratorNotify(enabled: Boolean): Boolean =
        update { current, now -> current.copy(curatorNotify = toggled(current.curatorNotify, enabled, now)) }

    /** Отзыв Информированного_согласия в настройках (1.8). */
    suspend fun revoke(): Boolean = update { current, _ -> current.copy(revoked = true) }

    /** Удаляет согласия («Удалить все данные», 15.6). */
    suspend fun clear(): Boolean = guarded { store.edit { it.remove(CONSENT) } }

    private suspend fun update(transform: (ConsentState, Timestamp) -> ConsentState): Boolean =
        guarded {
            val now = clock.timestamp()
            store.edit { prefs ->
                val next = transform(decode(prefs[CONSENT]), now)
                prefs[CONSENT] = json.encodeToString(ConsentState.serializer(), next)
            }
        }

    private suspend fun guarded(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun toggled(current: ToggleConsent, enabled: Boolean, now: Timestamp): ToggleConsent =
        if (current.enabled == enabled) current else ToggleConsent(enabled = enabled, changedAt = now)

    private fun decode(text: String?): ConsentState {
        if (text.isNullOrEmpty()) return ConsentState.Initial
        return try {
            json.decodeFromString(ConsentState.serializer(), text)
        } catch (e: SerializationException) {
            ConsentState.Initial
        } catch (e: IllegalArgumentException) {
            ConsentState.Initial
        }
    }

    private companion object {
        val CONSENT = stringPreferencesKey("consent_state")
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
