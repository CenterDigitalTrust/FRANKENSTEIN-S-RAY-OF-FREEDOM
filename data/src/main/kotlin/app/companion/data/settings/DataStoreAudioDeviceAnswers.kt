package app.companion.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.companion.core.speech.AudioDeviceAnswers
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray

/** Запомненное устройство для раздела настроек «Аудиоустройства» (26.11). Адреса устройства здесь нет. */
data class AudioDeviceEntry(val key: DeviceKey, val displayName: String, val answer: DeviceAnswer)

/**
 * [AudioDeviceAnswers] в DataStore (конфликт 8, Требование 8.3). Для каждого устройства хранятся только
 * хеш-ключ [DeviceKey], имя для показа и ответ; адреса в хранилище нет, из [DeviceKey] он не восстанавливается.
 * Ответы не входят в экспорт Записей_сессий: [app.companion.data.export.RecordExporter] их не читает.
 *
 * Ответы лежат одним JSON-значением под ключом `audio_devices`, поэтому хранилище можно делить с
 * [SettingsRepository], [ConsentRepository] и [SecretStore]. Файл DataStore создаёт `:app` в приватной папке
 * приложения; правила резервного копирования исключают его (15.2).
 *
 * [answers] и [devices] обновляются из [store] в [scope]. До первого чтения они пусты: каждое устройство,
 * которому нужен ответ, считается не приватным, и Подсказка уходит тихим уведомлением. Это безопасная сторона.
 * Нечитаемое значение и записи с повреждённым ключом или ответом пропускаются по той же причине.
 *
 * Если записать не удалось, [set] и [forget] ничего не меняют и не бросают исключение: ответ не запомнен,
 * и при следующем подключении вопрос задаётся снова.
 */
class DataStoreAudioDeviceAnswers(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
) : AudioDeviceAnswers {

    private val entries = MutableStateFlow<Map<DeviceKey, AudioDeviceEntry>>(emptyMap())
    private val answerState = MutableStateFlow<Map<DeviceKey, DeviceAnswer>>(emptyMap())

    override val answers: StateFlow<Map<DeviceKey, DeviceAnswer>> = answerState.asStateFlow()

    /** Запомненные устройства с именами для показа, по порядку первого ответа. */
    val devices: StateFlow<Map<DeviceKey, AudioDeviceEntry>> = entries.asStateFlow()

    init {
        scope.launch {
            store.data
                .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
                .map { decode(it[DEVICES]) }
                .collect(::publish)
        }
    }

    /** Текущие ответы прямо из хранилища, не дожидаясь первого обновления [answers]. */
    suspend fun current(): Map<DeviceKey, DeviceAnswer> =
        decode(readOrEmpty()[DEVICES]).mapValues { it.value.answer }

    override suspend fun set(key: DeviceKey, displayName: String, answer: DeviceAnswer) {
        val entry = AudioDeviceEntry(key, displayName.trim(), answer)
        update { it + (key to entry) }
    }

    override suspend fun forget(key: DeviceKey) {
        update { it - key }
    }

    /** Удаляет все ответы («Удалить все данные», 15.6). */
    suspend fun clear(): Boolean = guarded {
        val prefs = store.edit { it.remove(DEVICES) }
        publish(decode(prefs[DEVICES]))
    }

    private suspend fun update(transform: (Map<DeviceKey, AudioDeviceEntry>) -> Map<DeviceKey, AudioDeviceEntry>) {
        guarded {
            val prefs = store.edit { p -> write(p, transform(decode(p[DEVICES]))) }
            publish(decode(prefs[DEVICES]))
        }
    }

    private suspend fun readOrEmpty(): Preferences = try {
        store.data.first()
    } catch (e: IOException) {
        emptyPreferences()
    }

    private fun publish(map: Map<DeviceKey, AudioDeviceEntry>) {
        entries.value = map
        answerState.value = map.mapValues { it.value.answer }
    }

    private suspend fun guarded(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun write(prefs: MutablePreferences, map: Map<DeviceKey, AudioDeviceEntry>) {
        if (map.isEmpty()) {
            prefs.remove(DEVICES)
            return
        }
        prefs[DEVICES] = buildJsonArray {
            map.values.forEach { e ->
                add(
                    buildJsonObject {
                        put(FIELD_KEY, JsonPrimitive(e.key.sha256Hex))
                        put(FIELD_NAME, JsonPrimitive(e.displayName))
                        put(FIELD_ANSWER, JsonPrimitive(e.answer.name))
                    },
                )
            }
        }.toString()
    }

    private fun decode(text: String?): Map<DeviceKey, AudioDeviceEntry> {
        if (text.isNullOrEmpty()) return emptyMap()
        val items = try {
            json.parseToJsonElement(text).jsonArray
        } catch (e: SerializationException) {
            return emptyMap()
        } catch (e: IllegalArgumentException) {
            return emptyMap()
        }
        val result = LinkedHashMap<DeviceKey, AudioDeviceEntry>()
        for (item in items) {
            val entry = (item as? JsonObject)?.let(::entryOrNull) ?: continue
            result[entry.key] = entry
        }
        return result
    }

    private fun entryOrNull(obj: JsonObject): AudioDeviceEntry? {
        val hex = (obj[FIELD_KEY] as? JsonPrimitive)?.contentOrNull ?: return null
        val name = (obj[FIELD_NAME] as? JsonPrimitive)?.contentOrNull ?: ""
        val answerName = (obj[FIELD_ANSWER] as? JsonPrimitive)?.contentOrNull ?: return null
        val answer = DeviceAnswer.entries.firstOrNull { it.name == answerName } ?: return null
        val key = try {
            DeviceKey(hex)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return AudioDeviceEntry(key, name, answer)
    }

    private companion object {
        val DEVICES = stringPreferencesKey("audio_devices")
        const val FIELD_KEY = "key"
        const val FIELD_NAME = "name"
        const val FIELD_ANSWER = "answer"
        val json = Json { ignoreUnknownKeys = true }
    }
}
