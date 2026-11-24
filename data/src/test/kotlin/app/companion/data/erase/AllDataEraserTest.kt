package app.companion.data.erase

import app.companion.core.FakeClock
import app.companion.core.InMemoryReminderLogStore
import app.companion.core.InMemorySessionStore
import app.companion.core.consent.ConsentState
import app.companion.core.crypto.AesGcmCipher
import app.companion.core.escalation.ContactRole
import app.companion.core.model.Language
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.RecordId
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderLog
import app.companion.core.retention.RetentionPeriod
import app.companion.core.time.Timestamp
import app.companion.data.export.ExportFiles
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.DataStoreAudioDeviceAnswers
import app.companion.data.settings.SecretStore
import app.companion.data.settings.Settings
import app.companion.data.settings.SettingsRepository
import app.companion.data.settings.TempPreferences
import java.io.File
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AllDataEraserTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var prefs: TempPreferences
    private lateinit var exportDir: File
    private val sessions = InMemorySessionStore()
    private val logs = InMemoryReminderLogStore()
    private val cipher = AesGcmCipher({ SecretKeySpec(ByteArray(32) { 7 }, "AES") })
    private var keysPresent = true
    private var keysDeletable = true

    private lateinit var settings: SettingsRepository
    private lateinit var consent: ConsentRepository
    private lateinit var secrets: SecretStore
    private lateinit var audioDevices: DataStoreAudioDeviceAnswers
    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)

    @Before
    fun setUp() {
        prefs = TempPreferences(tmp.root.resolve("app.preferences_pb"))
        exportDir = tmp.root.resolve("export")
        // Одно хранилище на всё, как в `:app`: ключи репозиториев не пересекаются.
        settings = SettingsRepository(prefs.store)
        consent = ConsentRepository(prefs.store, FakeClock())
        secrets = SecretStore(prefs.store, cipher)
        audioDevices = DataStoreAudioDeviceAnswers(prefs.store, scope)
    }

    @After
    fun tearDown() = runTest {
        job.cancelAndJoin()
        prefs.close()
    }

    private fun eraser() = AllDataEraser(
        sessions = sessions,
        reminderLogs = logs,
        exportFiles = { ExportFiles.clear(exportDir) },
        secrets = secrets::clear,
        consent = consent::clear,
        audioDevices = audioDevices::clear,
        keystoreKeys = { if (keysDeletable) { keysPresent = false; true } else false },
        settings = settings::clear,
    )

    @Test
    fun deleteAllDataReturnsAppToFirstLaunch() = runTest {
        fill()

        assertTrue(eraser().deleteAllData())

        assertTrue(sessions.snapshot().isEmpty())
        assertTrue(sessions.openJournals().isEmpty())
        assertTrue(logs.snapshot().isEmpty())
        assertTrue(logs.claims().isEmpty())
        assertFalse(exportDir.exists())
        assertNull(secrets.apiKey())
        assertNull(secrets.contact(ContactRole.CURATOR))
        assertEquals(ConsentState.Initial, consent.current())
        assertTrue(audioDevices.current().isEmpty())
        assertTrue(audioDevices.answers.value.isEmpty())
        assertEquals(Settings.Default, settings.current())
        assertNull(settings.current().language)
        assertFalse(keysPresent)
    }

    @Test
    fun failedStepIsReportedAndOtherStepsStillRun() = runTest {
        fill()
        keysDeletable = false

        val report = eraser().erase()

        assertEquals(setOf(EraseStep.KEYSTORE_KEYS), report.failed)
        assertFalse(report.complete)
        assertTrue(sessions.snapshot().isEmpty())
        assertNull(secrets.apiKey())
        assertEquals(Settings.Default, settings.current())
        assertTrue(keysPresent)

        // Повтор после устранения сбоя завершает удаление.
        keysDeletable = true
        assertTrue(eraser().deleteAllData())
        assertFalse(keysPresent)
    }

    @Test
    fun deleteAllRecordsKeepsSettingsSecretsAndKeys() = runTest {
        fill()

        assertTrue(eraser().deleteAllRecords())

        assertTrue(sessions.snapshot().isEmpty())
        assertFalse(exportDir.exists())
        assertEquals(TEST_KEY, secrets.apiKey())
        assertEquals(mapOf(BUDS to DeviceAnswer.PRIVATE), audioDevices.current())
        assertEquals(Language("uk"), settings.current().language)
        assertEquals(RetentionPeriod.DAYS_30, settings.current().retention)
        assertTrue(keysPresent)
    }

    private suspend fun fill() {
        val ts = Timestamp(1_000, "Europe/Kyiv")
        sessions.upsert(
            ActiveSessionRecord(
                id = RecordId("a"), startedAt = ts, endedAt = Timestamp(1_600, "Europe/Kyiv"),
                closeReason = CloseReason.USER_STOP, pauses = emptyList(), triggers = emptyList(), agenda = emptyList(),
                replacements = emptyList(), escalations = emptyList(), positiveCount = 0,
            ),
        )
        logs.upsert(ReminderLog(LocalDate.of(2024, 1, 1), "Europe/Kyiv", ts))
        logs.claimShow(ReminderKey(LocalDate.of(2024, 1, 1), 1))
        ExportFiles.replace(exportDir, "records.json", "{}".toByteArray())
        assertTrue(secrets.setApiKey(TEST_KEY))
        assertTrue(secrets.setContact(ContactRole.CURATOR, "+380000000000"))
        assertTrue(consent.confirm("v1", Language("uk"), openAi = true, curatorNotify = false))
        settings.setLanguage(Language("uk"))
        settings.setRetention(RetentionPeriod.DAYS_30)
        audioDevices.set(BUDS, "Buds", DeviceAnswer.PRIVATE)
    }

    private companion object {
        const val TEST_KEY = "sk-test-0000"
        val BUDS = DeviceKey("b".repeat(64))
    }
}
