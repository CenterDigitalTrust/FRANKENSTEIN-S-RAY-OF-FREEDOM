package app.companion.data.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.retention.RetentionPeriod
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var prefs: TempPreferences

    @Before
    fun setUp() {
        prefs = TempPreferences(tmp.root.resolve("settings.preferences_pb"))
    }

    @After
    fun tearDown() = runTest { prefs.close() }

    @Test
    fun defaults() = runTest {
        val s = SettingsRepository(prefs.store).current()
        assertEquals(Settings.Default, s)
        assertEquals(LocalTime.of(21, 0), s.eveningTime)
        assertEquals("gpt-4o-mini", s.openAiModel)
        assertEquals(RetentionPeriod.NONE, s.retention)
        assertEquals(100, s.ttsVolumePercent)
        assertEquals(1.0f, s.ttsRate)
        assertEquals(null, s.language)
    }

    @Test
    fun valuesSurviveRestart() = runTest {
        val repo = SettingsRepository(prefs.store)
        repo.setLanguage(Language.UK)
        repo.setAddressForm(AddressForm.INFORMAL)
        repo.setEveningTime(LocalTime.of(20, 30))
        repo.setVoiceVolume(40)
        repo.setVoiceRate(1.5f)
        repo.setRetention(RetentionPeriod.DAYS_30)
        repo.setTextMode(true)
        repo.setExactAlarmRationaleShown(true)
        repo.setOpenAiModel("gpt-4o")

        val reopened = SettingsRepository(prefs.reopen()).current()
        assertEquals(
            Settings(
                language = Language.UK,
                addressForm = AddressForm.INFORMAL,
                eveningTime = LocalTime.of(20, 30),
                exactAlarmRationaleShown = true,
                textMode = true,
                ttsVolumePercent = 40,
                ttsRate = 1.5f,
                retention = RetentionPeriod.DAYS_30,
                openAiModel = "gpt-4o",
            ),
            reopened,
        )
    }

    @Test
    fun voiceValuesAreValidated() = runTest {
        val repo = SettingsRepository(prefs.store)
        assertEquals(60, repo.setVoiceVolume(57))
        assertEquals(2.0f, repo.setVoiceRate(3.7f))
        assertEquals(0, repo.setVoiceVolume(-20))
        assertEquals(0.5f, repo.setVoiceRate(0.1f))
        val s = repo.current()
        assertEquals(0, s.ttsVolumePercent)
        assertEquals(0.5f, s.ttsRate)
    }

    @Test
    fun blankModelFallsBackToDefault() = runTest {
        val repo = SettingsRepository(prefs.store)
        repo.setOpenAiModel("gpt-4o")
        repo.setOpenAiModel("   ")
        assertEquals(Settings.DEFAULT_OPENAI_MODEL, repo.current().openAiModel)
    }

    @Test
    fun clearRestoresDefaults() = runTest {
        val repo = SettingsRepository(prefs.store)
        repo.setLanguage(Language.RU)
        repo.setRetention(RetentionPeriod.DAYS_7)
        repo.clear()
        assertEquals(Settings.Default, repo.current())
    }

    /** Файл из версии с переключателем защиты входа (задача 26.7): старый ключ не мешает чтению и удаляется (Д12). */
    @Test
    fun legacyAppLockKeyIsIgnoredAndCleared() = runTest {
        val legacy = booleanPreferencesKey("settings_app_lock")
        prefs.store.edit {
            it[legacy] = true
            it[stringPreferencesKey("settings_retention")] = RetentionPeriod.DAYS_90.name
        }
        val repo = SettingsRepository(prefs.reopen())
        assertEquals(Settings(retention = RetentionPeriod.DAYS_90), repo.current())

        repo.clear()
        assertEquals(Settings.Default, repo.current())
        assertTrue(prefs.store.data.first().asMap().isEmpty())
    }
}
