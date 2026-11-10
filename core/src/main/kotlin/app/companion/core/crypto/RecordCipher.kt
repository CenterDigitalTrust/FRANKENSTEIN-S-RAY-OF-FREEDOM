package app.companion.core.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Зашифрованные данные: IV (12 байт) + шифротекст + тег аутентификации. */
class Sealed(bytes: ByteArray) {
    private val data = bytes.copyOf()
    val bytes: ByteArray get() = data.copyOf()

    override fun equals(other: Any?): Boolean = other is Sealed && data.contentEquals(other.data)
    override fun hashCode(): Int = data.contentHashCode()
    override fun toString(): String = "Sealed(${data.size} bytes)"
}

/** Ошибка расшифровки: данные повреждены, изменены или ключ другой. */
class RecordCipherException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Шифрование Записей (15.9). Реализация с ключом из Android Keystore — в `:data` (задача 20.1). */
interface RecordCipher {
    fun encrypt(plain: ByteArray): Sealed

    /** @throws RecordCipherException если данные изменены или не расшифровываются. */
    fun decrypt(sealed: Sealed): ByteArray
}

/** AES-256-GCM через JCA. Случайный IV 12 байт ставится в начало, тег 128 бит в конце. */
class AesGcmCipher(
    private val key: () -> SecretKey,
    private val random: SecureRandom = SecureRandom(),
) : RecordCipher {

    override fun encrypt(plain: ByteArray): Sealed {
        val k = checkedKey()
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(TAG_BITS, iv))
        return Sealed(iv + cipher.doFinal(plain))
    }

    override fun decrypt(sealed: Sealed): ByteArray {
        val data = sealed.bytes
        if (data.size < IV_BYTES + TAG_BITS / 8) throw RecordCipherException("sealed data too short")
        val k = checkedKey()
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
            cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
        } catch (e: GeneralSecurityException) {
            throw RecordCipherException("decryption failed", e)
        }
    }

    private fun checkedKey(): SecretKey {
        val k = key()
        require(k.algorithm.equals("AES", ignoreCase = true)) { "AES key required" }
        // У ключей Keystore encoded == null; программный ключ проверяем на 256 бит.
        k.encoded?.let { require(it.size == KEY_BYTES) { "AES-256 key required" } }
        return k
    }

    companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_BYTES = 32
    }
}
