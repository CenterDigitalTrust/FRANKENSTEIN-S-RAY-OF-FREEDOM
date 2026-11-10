package app.companion.core.signing

import app.companion.core.record.DaySummary
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Результат проверки подписи: «целостность подтверждена» / «целостность нарушена» (21.3, 21.6). */
enum class IntegrityResult { CONFIRMED, BROKEN }

/** Проверка подписи Итога_дня только средствами JCA (21.3). */
class SignatureVerifier {
    /** Пересчитывает SHA-256, сравнивает с hashHex и проверяет подпись SHA256withECDSA открытым ключом. */
    fun verify(summary: DaySummary, signed: SignedSummary, publicKeyX509: ByteArray): IntegrityResult = try {
        val bytes = DaySummaryCanonicalizer.bytes(summary)
        val hash = DaySummaryCanonicalizer.sha256Hex(bytes)
        val hashOk = MessageDigest.isEqual(hash.toByteArray(), signed.hashHex.lowercase().toByteArray())
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKeyX509))
        val sig = Signature.getInstance(ALGORITHM).apply {
            initVerify(key)
            update(bytes)
        }
        val sigOk = sig.verify(Base64.getDecoder().decode(signed.signatureB64))
        if (hashOk && sigOk) IntegrityResult.CONFIRMED else IntegrityResult.BROKEN
    } catch (e: Exception) {
        // Повреждённый ключ, Base64 или DER подписи означают нарушение целостности.
        IntegrityResult.BROKEN
    }

    companion object {
        const val ALGORITHM = "SHA256withECDSA"
    }
}
