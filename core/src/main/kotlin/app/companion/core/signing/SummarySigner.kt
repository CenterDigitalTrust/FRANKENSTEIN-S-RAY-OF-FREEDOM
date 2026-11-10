package app.companion.core.signing

import app.companion.core.record.DaySummary

/**
 * Подписывает каноническую сериализацию Итога_дня алгоритмом `SHA256withECDSA` (21.2).
 * Ошибка возвращается как `Result.failure(SigningFailure)`; вызывающий сохраняет Итог_дня
 * с отметкой «без подписи» и показывает сообщение (21.5).
 */
interface SummarySigner {
    suspend fun sign(summary: DaySummary): Result<SignedSummary> // ≤ 2 с (21.2)

    /** Открытый ключ в формате X.509 SubjectPublicKeyInfo для [SignatureVerifier]. */
    fun publicKeyX509(): ByteArray
}

/** Типизированная ошибка подписи (21.5). */
class SigningFailure(val reason: Reason, cause: Throwable? = null) : Exception("signing failed: $reason", cause) {
    enum class Reason { KEY_UNAVAILABLE, SIGNATURE_ERROR, TIMEOUT }
}
