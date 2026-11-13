package app.companion.data.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.companion.core.crypto.RecordCipherException
import app.companion.core.crypto.Sealed
import app.companion.core.record.DayRating
import app.companion.core.record.DaySummary
import app.companion.core.signing.IntegrityResult
import app.companion.core.signing.SignatureVerifier
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Проверки на устройстве: AndroidKeyStore в JVM-тестах недоступен (15.1, 15.11, 21.2). */
@RunWith(AndroidJUnit4::class)
class KeystoreCryptoTest {

    private val keys = KeystoreKeys(recordsAlias = "test_records_aes", summaryAlias = "test_summary_ec")
    private val cipher = KeystoreAesCipher(keys)
    private val signer = KeystoreEcSigner(keys)
    private val summary = DaySummary(DayRating.Value(4), listOf("Позвонил куратору"), listOf("Спор"), null)

    @After
    fun cleanUp() {
        keys.deleteAll()
    }

    @Test
    fun roundTripRestoresPlainText() {
        val plain = "запись сессии".toByteArray()
        val sealed = cipher.encrypt(plain)
        assertEquals(KeystoreAesCipher.IV_BYTES + plain.size + 16, sealed.bytes.size)
        assertArrayEquals(plain, cipher.decrypt(sealed))
        assertNotEquals(sealed, cipher.encrypt(plain)) // новый IV на каждое шифрование
    }

    @Test
    fun tamperedDataIsRejected() {
        val bytes = cipher.encrypt("данные".toByteArray()).bytes
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        try {
            cipher.decrypt(Sealed(bytes))
            fail("tampered data must not decrypt")
        } catch (expected: RecordCipherException) {
        }
    }

    @Test
    fun signatureVerifiesWithCoreVerifier() = runBlocking {
        val signed = signer.sign(summary).getOrThrow()
        val verifier = SignatureVerifier()
        assertEquals(IntegrityResult.CONFIRMED, verifier.verify(summary, signed, signer.publicKeyX509()))
        val changed = summary.copy(wentWell = listOf("другое"))
        assertEquals(IntegrityResult.BROKEN, verifier.verify(changed, signed, signer.publicKeyX509()))
    }

    @Test
    fun deletingKeysRemovesThem() = runBlocking {
        cipher.encrypt(byteArrayOf(1))
        signer.sign(summary).getOrThrow()
        assertTrue(keys.hasRecordsKey() && keys.hasSummaryKey())
        assertTrue(keys.deleteAll())
        assertFalse(keys.hasRecordsKey())
        assertFalse(keys.hasSummaryKey())
    }

    @Test
    fun decryptAfterKeyDeletionIsKeyUnavailable() {
        val sealed = cipher.encrypt("x".toByteArray())
        assertTrue(cipher.deleteKey())
        try {
            cipher.decrypt(sealed)
            fail("missing key must be reported")
        } catch (expected: KeyUnavailableException) {
            assertEquals(app.companion.core.record.StorageFailure.KEY_UNAVAILABLE, expected.failure)
        }
    }

    @Test
    fun oldSignatureFailsAfterKeyRotation() = runBlocking {
        val signed = signer.sign(summary).getOrThrow()
        assertTrue(signer.deleteKey())
        val result = SignatureVerifier().verify(summary, signed, signer.publicKeyX509())
        assertEquals(IntegrityResult.BROKEN, result)
        assertTrue(signer.sign(summary).isSuccess)
    }
}
