package app.companion.data.crypto

import app.companion.core.crypto.RecordCipher
import app.companion.core.crypto.RecordCipherException
import app.companion.core.crypto.Sealed
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM с ключом `companion_records_aes` из Android Keystore (15.1, 15.9).
 * Формат совпадает с `AesGcmCipher` из `:core`: IV 12 байт, затем шифротекст и тег 128 бит.
 * IV выбирает Keystore (randomized encryption), поэтому `AesGcmCipher` с внешним IV здесь не подходит.
 *
 * Ошибки ключа — [KeyUnavailableException] (→ `StorageFailure.KEY_UNAVAILABLE`, экран 15.11);
 * изменённые или чужие данные — [RecordCipherException].
 */
class KeystoreAesCipher(private val keys: KeystoreKeys = KeystoreKeys()) : RecordCipher {

    /** @throws KeyUnavailableException если ключ недоступен. */
    override fun encrypt(plain: ByteArray): Sealed {
        val key = keys.recordsKey(create = true)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            if (iv == null || iv.size != IV_BYTES) throw KeyUnavailableException("unexpected IV from keystore")
            Sealed(iv + cipher.doFinal(plain))
        } catch (e: GeneralSecurityException) {
            throw KeyUnavailableException("encryption failed", e)
        } catch (e: ProviderException) {
            throw KeyUnavailableException("encryption failed", e)
        }
    }

    /**
     * @throws RecordCipherException если данные изменены или не расшифровываются.
     * @throws KeyUnavailableException если ключа нет или он стал недействительным.
     */
    override fun decrypt(sealed: Sealed): ByteArray {
        val data = sealed.bytes
        if (data.size < IV_BYTES + TAG_BITS / 8) throw RecordCipherException("sealed data too short")
        val key = keys.recordsKey(create = false)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
            cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
        } catch (e: Exception) {
            when (KeyErrors.classify(e)) {
                KeyErrorKind.KEY_UNAVAILABLE -> throw KeyUnavailableException("decryption key unavailable", e)
                else -> throw RecordCipherException("decryption failed", e)
            }
        }
    }

    /** Удаляет AES-ключ Записей; после этого старые Записи не расшифровать. */
    fun deleteKey(): Boolean = keys.deleteRecordsKey()

    companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
