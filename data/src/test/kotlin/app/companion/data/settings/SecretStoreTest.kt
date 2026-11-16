package app.companion.data.settings

import app.companion.core.crypto.AesGcmCipher
import app.companion.core.escalation.ContactRole
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecretStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var prefs: TempPreferences
    private val file get() = tmp.root.resolve("secrets.preferences_pb")
    private val cipher = cipherWith(1)

    @Before
    fun setUp() {
        prefs = TempPreferences(file)
    }

    @After
    fun tearDown() = runTest { prefs.close() }

    @Test
    fun apiKeyIsEncryptedAndMasked() = runTest {
        val secrets = SecretStore(prefs.store, cipher)
        assertFalse(secrets.hasApiKey())
        assertEquals(ApiKeyState.ABSENT, secrets.apiKeyState.first())
        assertEquals("", secrets.maskedApiKey.first())

        assertTrue(secrets.setApiKey("  $TEST_KEY "))

        val reopened = SecretStore(prefs.reopen(), cipher)
        assertTrue(reopened.hasApiKey())
        assertEquals(ApiKeyState.PRESENT, reopened.apiKeyState.first())
        assertEquals(TEST_KEY, reopened.apiKey())
        assertEquals("••••0000", reopened.maskedApiKey.first())
        assertFalse("plain key on disk", String(file.readBytes(), Charsets.ISO_8859_1).contains(TEST_KEY))
    }

    @Test
    fun contactsAreEncryptedAndRoundTrip() = runTest {
        val secrets = SecretStore(prefs.store, cipher)
        assertTrue(secrets.setContact(ContactRole.CURATOR, "+380501112233"))
        assertTrue(secrets.setContact(ContactRole.TRUSTED_PERSON, "+380671234567"))

        val contacts = secrets.contacts.first()
        assertEquals(UserContacts("+380501112233", "+380671234567"), contacts)
        assertFalse(contacts.toString().contains("+380"))
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("380501112233"))

        assertTrue(secrets.setContact(ContactRole.CURATOR, " "))
        assertNull(secrets.contact(ContactRole.CURATOR))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { secrets.setContact(ContactRole.HELPLINE, "112") }
        }
    }

    @Test
    fun undecryptableValueCountsAsMissing() = runTest {
        SecretStore(prefs.store, cipher).setApiKey(TEST_KEY)
        val otherKey = SecretStore(prefs.store, cipherWith(2))
        assertNull(otherKey.apiKey())
        assertEquals("", otherKey.maskedApiKey.first())
    }

    @Test
    fun invalidMarkResetsOnNewKey() = runTest {
        val secrets = SecretStore(prefs.store, cipher)
        assertTrue(secrets.setApiKey(TEST_KEY))
        assertTrue(secrets.markApiKeyInvalid())
        assertEquals(ApiKeyState.INVALID, secrets.apiKeyState.first())
        assertTrue(secrets.setApiKey("sk-test-1111"))
        assertEquals(ApiKeyState.PRESENT, secrets.apiKeyState.first())
    }

    @Test
    fun clearRemovesSecretsAndKey() = runTest {
        var keyDeleted = false
        val secrets = SecretStore(prefs.store, cipher) { keyDeleted = true; true }
        secrets.setApiKey(TEST_KEY)
        secrets.setContact(ContactRole.CURATOR, "+380501112233")

        assertTrue(secrets.clear())
        assertTrue(keyDeleted)
        assertFalse(secrets.hasApiKey())
        assertEquals(UserContacts.NONE, secrets.contacts.first())
    }

    @Test
    fun failedWriteReturnsFalse() = runTest {
        val secrets = SecretStore(FailingWrites(prefs.store), cipher)
        assertFalse(secrets.setApiKey(TEST_KEY))
        assertFalse(secrets.hasApiKey())
    }

    private fun cipherWith(seed: Int) = SecretKeySpec(ByteArray(32) { (it + seed).toByte() }, "AES")
        .let { key -> AesGcmCipher({ key }) }

    private companion object {
        const val TEST_KEY = "sk-test-0000"
    }
}
