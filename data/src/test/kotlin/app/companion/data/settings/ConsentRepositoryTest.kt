package app.companion.data.settings

import app.companion.core.consent.ConsentState
import app.companion.core.consent.InformedConsent
import app.companion.core.consent.ToggleConsent
import app.companion.core.model.Language
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConsentRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var prefs: TempPreferences
    private val clock = MutableClock(Instant.parse("2025-03-01T08:15:30Z"))
    private val zone = "Europe/Kyiv"

    @Before
    fun setUp() {
        prefs = TempPreferences(tmp.root.resolve("consent.preferences_pb"))
    }

    @After
    fun tearDown() = runTest { prefs.close() }

    @Test
    fun confirmStoresTimeVersionLanguageAndToggles() = runTest {
        val repo = ConsentRepository(prefs.store, clock)
        assertEquals(ConsentState.Initial, repo.current())

        assertTrue(repo.confirm("v3", Language.UK, openAi = true, curatorNotify = false))

        val at = Timestamp(clock.instant.epochSecond, zone)
        assertEquals(
            ConsentState(
                informed = InformedConsent(at = at, textVersion = "v3", language = Language.UK),
                openAi = ToggleConsent(enabled = true, changedAt = at),
                curatorNotify = ToggleConsent.Off,
                revoked = false,
            ),
            ConsentRepository(prefs.reopen(), clock).current(),
        )
    }

    @Test
    fun toggleChangesAreSavedWithTime() = runTest {
        val repo = ConsentRepository(prefs.store, clock)
        repo.confirm("v1", Language.RU, openAi = false, curatorNotify = false)

        clock.instant = clock.instant.plusSeconds(60)
        assertTrue(repo.setCuratorNotify(true))
        val enabledAt = Timestamp(clock.instant.epochSecond, zone)
        assertEquals(ToggleConsent(true, enabledAt), repo.current().curatorNotify)

        // То же значение не меняет время последнего изменения.
        clock.instant = clock.instant.plusSeconds(60)
        assertTrue(repo.setCuratorNotify(true))
        assertEquals(ToggleConsent(true, enabledAt), repo.current().curatorNotify)

        assertTrue(repo.setOpenAi(true))
        assertTrue(repo.setOpenAi(false))
        assertEquals(ToggleConsent(false, Timestamp(clock.instant.epochSecond, zone)), repo.current().openAi)
    }

    @Test
    fun failedWriteReturnsFalseAndKeepsConsentMissing() = runTest {
        val repo = ConsentRepository(FailingWrites(prefs.store), clock)
        assertFalse(repo.confirm("v1", Language.EN, openAi = true, curatorNotify = true))
        assertFalse(repo.setOpenAi(true))
        assertEquals(ConsentState.Initial, repo.current())
    }

    @Test
    fun revokeThenConfirmAgain() = runTest {
        val repo = ConsentRepository(prefs.store, clock)
        repo.confirm("v1", Language.UK, openAi = false, curatorNotify = false)
        assertTrue(repo.revoke())
        assertTrue(repo.current().revoked)
        repo.confirm("v2", Language.UK, openAi = false, curatorNotify = false)
        assertFalse(repo.current().revoked)
        assertEquals("v2", repo.current().informed?.textVersion)
    }

    @Test
    fun clearRemovesConsent() = runTest {
        val repo = ConsentRepository(prefs.store, clock)
        repo.confirm("v1", Language.UK, openAi = true, curatorNotify = true)
        assertTrue(repo.clear())
        assertEquals(ConsentState.Initial, repo.current())
    }

    inner class MutableClock(var instant: Instant) : Clock {
        override fun now(): Instant = instant
        override fun zone(): ZoneId = ZoneId.of(zone)
    }
}
