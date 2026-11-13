package app.companion.data.crypto

import app.companion.core.record.StorageFailure
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.NoSuchAlgorithmException
import java.security.NoSuchProviderException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

/**
 * Ключ Keystore недоступен: удалён, стал недействительным или хранилище не отвечает (15.11, 21.5).
 * Хранилища переводят его в [StorageFailure.KEY_UNAVAILABLE]; автоудаления данных нет.
 */
class KeyUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    val failure: StorageFailure get() = StorageFailure.KEY_UNAVAILABLE
}

/** Класс ошибки криптооперации. */
internal enum class KeyErrorKind { KEY_UNAVAILABLE, TAMPERED, OTHER }

internal object KeyErrors {
    private const val MAX_DEPTH = 8

    /**
     * Проходит по цепочке причин. `AEADBadTagException` — данные изменены или ключ другой.
     * `KeyPermanentlyInvalidatedException` наследует `InvalidKeyException`, поэтому попадает в KEY_UNAVAILABLE.
     */
    fun classify(error: Throwable): KeyErrorKind {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < MAX_DEPTH) {
            when (e) {
                is AEADBadTagException -> return KeyErrorKind.TAMPERED
                is KeyUnavailableException,
                is InvalidKeyException,
                is UnrecoverableKeyException,
                is KeyStoreException,
                is NoSuchProviderException,
                is NoSuchAlgorithmException,
                is ProviderException,
                -> return KeyErrorKind.KEY_UNAVAILABLE
            }
            if (e.javaClass.name == ANDROID_KEYSTORE_EXCEPTION) return KeyErrorKind.KEY_UNAVAILABLE
            e = e.cause
            depth++
        }
        return KeyErrorKind.OTHER
    }

    /** Ошибка хранилища для ответа `SessionStore`: null, если ошибка не связана с ключом. */
    fun storageFailureOf(error: Throwable): StorageFailure? =
        if (classify(error) == KeyErrorKind.KEY_UNAVAILABLE) StorageFailure.KEY_UNAVAILABLE else null

    private const val ANDROID_KEYSTORE_EXCEPTION = "android.security.KeyStoreException"
}
