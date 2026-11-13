package app.companion.data.crypto

import app.companion.core.record.DaySummary
import app.companion.core.signing.DaySummaryCanonicalizer
import app.companion.core.signing.SignatureVerifier
import app.companion.core.signing.SignedSummary
import app.companion.core.signing.SigningFailure
import app.companion.core.signing.SummarySigner
import app.companion.core.time.Clock
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Подпись Итога_дня ключом `companion_summary_ec` (EC P-256, неэкспортируемый) алгоритмом
 * `SHA256withECDSA` над каноническими байтами (21.2). Ответ не дольше [timeoutMillis];
 * иначе `SigningFailure(TIMEOUT)`. Ошибки ключа — `SigningFailure(KEY_UNAVAILABLE)` (21.5).
 */
class KeystoreEcSigner(
    private val keys: KeystoreKeys = KeystoreKeys(),
    private val clock: Clock = Clock.System,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MS,
) : SummarySigner {

    // Операция Keystore блокирует поток и не реагирует на отмену, поэтому ждём её с таймаутом,
    // не привязывая к вызывающей корутине: вызывающий получает ответ не позже timeoutMillis.
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override suspend fun sign(summary: DaySummary): Result<SignedSummary> {
        val work = scope.async { signNow(summary) }
        val result = withTimeoutOrNull(timeoutMillis) { work.await() }
        if (result == null) {
            work.cancel()
            return Result.failure(SigningFailure(SigningFailure.Reason.TIMEOUT))
        }
        return result
    }

    /** X.509 SubjectPublicKeyInfo. @throws SigningFailure с причиной KEY_UNAVAILABLE. */
    override fun publicKeyX509(): ByteArray = try {
        keys.summaryPublicKey().encoded
    } catch (e: Exception) {
        throw SigningFailure(SigningFailure.Reason.KEY_UNAVAILABLE, e)
    }

    /** Удаляет ключ подписи; новые подписи будут сделаны новым ключом. */
    fun deleteKey(): Boolean = keys.deleteSummaryKey()

    private fun signNow(summary: DaySummary): Result<SignedSummary> = try {
        val bytes = DaySummaryCanonicalizer.bytes(summary)
        val key = keys.summaryPrivateKey()
        val signature = Signature.getInstance(SignatureVerifier.ALGORITHM).run {
            initSign(key)
            update(bytes)
            sign()
        }
        Result.success(
            SignedSummary(
                hashHex = DaySummaryCanonicalizer.sha256Hex(bytes),
                signatureB64 = Base64.getEncoder().encodeToString(signature),
                signedAt = clock.timestamp(),
            ),
        )
    } catch (e: Exception) {
        val reason = when (KeyErrors.classify(e)) {
            KeyErrorKind.KEY_UNAVAILABLE -> SigningFailure.Reason.KEY_UNAVAILABLE
            else -> SigningFailure.Reason.SIGNATURE_ERROR
        }
        Result.failure(SigningFailure(reason, e))
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 2_000L
    }
}
