package app.companion.data.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreAudioDeviceAnswersTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var prefs: TempPreferences
    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)
    private val file get() = tmp.root.resolve("app.preferences_pb")

    @Before
    fun setUp() {
        prefs = TempPreferences(file)
    }

    @After
    fun tearDown() = runTest {
        job.cancelAndJoin()
        prefs.close()
    }

    @Test
    fun setUpdatesAnswersAndSurvivesRestart() = runTest {
        val repo = DataStoreAudioDeviceAnswers(prefs.store, scope)

        repo.set(BUDS, "  Buds Pro ", DeviceAnswer.PRIVATE)
        repo.set(SPEAKER, "JBL Go", DeviceAnswer.NOT_PRIVATE)

        val expected = mapOf(BUDS to DeviceAnswer.PRIVATE, SPEAKER to DeviceAnswer.NOT_PRIVATE)
        assertEquals(expected, repo.answers.value)
        assertEquals("Buds Pro", repo.devices.value.getValue(BUDS).displayName)

        // Новый экземпляр на том же файле читает ответы и публикует их в StateFlow.
        val reopened = DataStoreAudioDeviceAnswers(prefs.reopen(), scope)
        assertEquals(expected, reopened.current())
        assertEquals(expected, withTimeout(5_000) { reopened.answers.first { it.isNotEmpty() } })
        assertEquals(listOf("Buds Pro", "JBL Go"), reopened.devices.value.values.map { it.displayName })
    }

    @Test
    fun settingsChangeAnswerAndForgetRemovesDevice() = runTest {
        val repo = DataStoreAudioDeviceAnswers(prefs.store, scope)
        repo.set(BUDS, "Buds", DeviceAnswer.PRIVATE)

        // Переключатель в настройках «Аудиоустройства».
        repo.set(BUDS, "Buds", DeviceAnswer.NOT_PRIVATE)
        assertEquals(mapOf(BUDS to DeviceAnswer.NOT_PRIVATE), repo.answers.value)

        // «Забыть устройство»: ответа нет, при следующем подключении вопрос задаётся снова.
        repo.forget(BUDS)
        assertTrue(repo.answers.value.isEmpty())
        assertTrue(DataStoreAudioDeviceAnswers(prefs.reopen(), scope).current().isEmpty())
    }

    @Test
    fun onlyKeyNameAndAnswerAreStored() = runTest {
        val repo = DataStoreAudioDeviceAnswers(prefs.store, scope)
        repo.set(BUDS, "Buds", DeviceAnswer.PRIVATE)

        val raw = prefs.store.data.first()[stringPreferencesKey("audio_devices")]
        assertEquals("""[{"key":"${BUDS.sha256Hex}","name":"Buds","answer":"PRIVATE"}]""", raw)
    }

    @Test
    fun clearRemovesAllAnswers() = runTest {
        val repo = DataStoreAudioDeviceAnswers(prefs.store, scope)
        repo.set(BUDS, "Buds", DeviceAnswer.PRIVATE)

        assertTrue(repo.clear())

        assertTrue(repo.answers.value.isEmpty())
        assertTrue(DataStoreAudioDeviceAnswers(prefs.reopen(), scope).current().isEmpty())
    }

    @Test
    fun damagedEntriesAreSkipped() = runTest {
        val key = stringPreferencesKey("audio_devices")
        prefs.store.edit {
            it[key] = """[{"key":"not-a-hash","name":"x","answer":"PRIVATE"},""" +
                """{"key":"${BUDS.sha256Hex}","name":"Buds","answer":"MAYBE"},""" +
                """{"key":"${SPEAKER.sha256Hex}","name":"JBL","answer":"NOT_PRIVATE"}]"""
        }
        assertEquals(
            mapOf(SPEAKER to DeviceAnswer.NOT_PRIVATE),
            DataStoreAudioDeviceAnswers(prefs.store, scope).current(),
        )

        prefs.store.edit { it[key] = "{broken" }
        assertTrue(DataStoreAudioDeviceAnswers(prefs.store, scope).current().isEmpty())
    }

    @Test
    fun failedWriteKeepsPreviousAnswers() = runTest {
        val repo = DataStoreAudioDeviceAnswers(prefs.store, scope)
        repo.set(BUDS, "Buds", DeviceAnswer.PRIVATE)

        val failing = DataStoreAudioDeviceAnswers(FailingWrites(prefs.store), scope)
        failing.set(BUDS, "Buds", DeviceAnswer.NOT_PRIVATE)
        failing.forget(BUDS)
        assertFalse(failing.clear())

        assertEquals(mapOf(BUDS to DeviceAnswer.PRIVATE), repo.current())
    }

    private companion object {
        val BUDS = DeviceKey("a".repeat(64))
        val SPEAKER = DeviceKey("0123456789abcdef".repeat(4))
    }
}
