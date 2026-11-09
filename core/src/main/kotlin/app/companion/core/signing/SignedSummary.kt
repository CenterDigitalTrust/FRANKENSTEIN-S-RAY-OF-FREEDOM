package app.companion.core.signing

import app.companion.core.time.Timestamp
import kotlinx.serialization.Serializable

/** Хеш SHA-256 (hex), подпись (Base64) и время подписи Итога_дня (21.2). */
@Serializable
data class SignedSummary(val hashHex: String, val signatureB64: String, val signedAt: Timestamp)
