package app.companion.data.store

import android.database.sqlite.SQLiteFullException
import app.companion.core.crypto.Sealed
import app.companion.core.record.StorageFailure
import app.companion.data.crypto.KeyErrors
import java.time.Instant

/** Разбиение `Sealed` (IV + шифротекст + тег) на колонки `iv` и `payload`. */
internal object SealedColumns {
    const val IV_BYTES = 12

    fun split(sealed: Sealed): Pair<ByteArray, ByteArray> {
        val bytes = sealed.bytes
        require(bytes.size > IV_BYTES) { "sealed data too short" }
        return bytes.copyOfRange(0, IV_BYTES) to bytes.copyOfRange(IV_BYTES, bytes.size)
    }

    fun join(iv: ByteArray, payload: ByteArray): Sealed = Sealed(iv + payload)
}

/** Перевод исключения хранилища в [StorageFailure] для `SaveResult.Failed` (14.9, 15.11, 15.12). */
internal object StorageErrors {
    private const val MAX_DEPTH = 8

    fun failureOf(error: Throwable): StorageFailure {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < MAX_DEPTH) {
            if (e is SQLiteFullException) return StorageFailure.NO_SPACE
            e = e.cause
            depth++
        }
        return KeyErrors.storageFailureOf(error) ?: StorageFailure.IO
    }
}

/**
 * Наименьшая целая секунда s, для которой `Instant.ofEpochSecond(s)` не раньше [instant].
 * Время записей хранится в секундах, поэтому `t < instant` ⇔ `t < ceilSeconds(instant)`.
 */
internal fun ceilSeconds(instant: Instant): Long =
    if (instant.nano == 0) instant.epochSecond else instant.epochSecond + 1
