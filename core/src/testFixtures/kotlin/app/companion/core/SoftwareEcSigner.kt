package app.companion.core

import app.companion.core.record.DaySummary
import app.companion.core.signing.DaySummaryCanonicalizer
import app.companion.core.signing.SignatureVerifier
import app.companion.core.signing.SignedSummary
import app.companion.core.signing.SigningFailure
import app.companion.core.signing.SummarySigner
import app.companion.core.time.Clock
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * Программный подписчик EC P-256 для тестов `:core` (на устройстве — `KeystoreEcSigner`, 20.1).
 * [failWith] не null — каждая подпись завершается этой ошибкой (21.5).
 */
class SoftwareEcSigner(
    private val clock: Clock = FakeClock(),
    private val keyPair: KeyPair = generateKeyPair(),
    var failWith: SigningFailure.Reason? = null,
) : SummarySigner {
    override suspend fun sign(summary: DaySummary): Result<SignedSummary> {
        failWith?.let { return Result.failure(SigningFailure(it)) }
        return try {
            val bytes = DaySummaryCanonicalizer.bytes(summary)
            val sig = Signature.getInstance(SignatureVerifier.ALGORITHM).apply {
                initSign(keyPair.private)
                update(bytes)
            }.sign()
            Result.success(
                SignedSummary(DaySummaryCanonicalizer.sha256Hex(bytes), Base64.getEncoder().encodeToString(sig), clock.timestamp()),
            )
        } catch (e: Exception) {
            Result.failure(SigningFailure(SigningFailure.Reason.SIGNATURE_ERROR, e))
        }
    }

    override fun publicKeyX509(): ByteArray = keyPair.public.encoded

    companion object {
        fun generateKeyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }
}
