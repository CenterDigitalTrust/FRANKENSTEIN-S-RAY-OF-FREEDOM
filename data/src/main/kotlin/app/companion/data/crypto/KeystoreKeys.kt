package app.companion.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Ключи в Android Keystore: AES-256-GCM для Записей (15.1) и EC P-256 для подписи Итога_дня (21.2).
 * Ключи неэкспортируемые. Любая ошибка доступа к хранилищу — [KeyUnavailableException].
 */
class KeystoreKeys(
    val recordsAlias: String = RECORDS_AES_ALIAS,
    val summaryAlias: String = SUMMARY_EC_ALIAS,
) {

    /** AES-ключ Записей. При [create] = false отсутствующий ключ — ошибка: старые данные им не открыть. */
    fun recordsKey(create: Boolean): SecretKey = guarded("records key") {
        synchronized(LOCK) {
            val ks = keyStore()
            (ks.getKey(recordsAlias, null) as? SecretKey)
                ?: if (create) generateAes() else throw KeyUnavailableException("records key missing")
        }
    }

    /** Закрытый EC-ключ подписи; создаётся при первом обращении. */
    fun summaryPrivateKey(): PrivateKey = guarded("summary key") {
        synchronized(LOCK) {
            ensureEc()
            keyStore().getKey(summaryAlias, null) as? PrivateKey
                ?: throw KeyUnavailableException("summary key missing")
        }
    }

    /** Открытый EC-ключ подписи; создаётся при первом обращении. */
    fun summaryPublicKey(): PublicKey = guarded("summary public key") {
        synchronized(LOCK) {
            ensureEc()
            keyStore().getCertificate(summaryAlias)?.publicKey
                ?: throw KeyUnavailableException("summary certificate missing")
        }
    }

    fun deleteRecordsKey(): Boolean = delete(recordsAlias)

    fun deleteSummaryKey(): Boolean = delete(summaryAlias)

    /** Удаляет оба ключа («Удалить все данные», 15.6). true, если обоих ключей больше нет. */
    fun deleteAll(): Boolean {
        val records = deleteRecordsKey()
        val summary = deleteSummaryKey()
        return records && summary
    }

    fun hasRecordsKey(): Boolean = contains(recordsAlias)

    fun hasSummaryKey(): Boolean = contains(summaryAlias)

    private fun contains(alias: String): Boolean = guarded("contains") {
        synchronized(LOCK) { keyStore().containsAlias(alias) }
    }

    private fun delete(alias: String): Boolean = try {
        synchronized(LOCK) {
            val ks = keyStore()
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
            !ks.containsAlias(alias)
        }
    } catch (e: Exception) {
        false
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun generateAes(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            recordsAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_BITS)
            // Фоновый сервис пишет Записи без разблокировки (design.md, EncryptedSessionStore).
            .setUserAuthenticationRequired(false)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    private fun ensureEc() {
        val ks = keyStore()
        if (ks.containsAlias(summaryAlias) && ks.getCertificate(summaryAlias) != null) return
        if (ks.containsAlias(summaryAlias)) ks.deleteEntry(summaryAlias)
        val spec = KeyGenParameterSpec.Builder(
            summaryAlias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec(EC_CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(false)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
            .apply { initialize(spec) }
            .generateKeyPair()
    }

    private inline fun <T> guarded(what: String, block: () -> T): T = try {
        block()
    } catch (e: KeyUnavailableException) {
        throw e
    } catch (e: Exception) {
        throw KeyUnavailableException("$what unavailable", e)
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val RECORDS_AES_ALIAS = "companion_records_aes"
        const val SUMMARY_EC_ALIAS = "companion_summary_ec"
        const val AES_KEY_BITS = 256
        const val EC_CURVE = "secp256r1"
        private val LOCK = Any()
    }
}
