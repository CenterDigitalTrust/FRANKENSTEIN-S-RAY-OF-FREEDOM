package app.companion.core.signing

import app.companion.core.record.DaySummary
import java.security.MessageDigest
import kotlinx.serialization.json.Json

/**
 * Канонические байты Итога_дня (21.2). Отметки «не подходит» и «выполнено» у Рекомендаций
 * ставятся после подписи (13.6, 13.7), поэтому в подписываемую форму не входят.
 */
object DaySummaryCanonicalizer {
    private val json = Json { encodeDefaults = true; explicitNulls = true }

    fun bytes(summary: DaySummary): ByteArray {
        val unmarked = summary.copy(
            plan = summary.plan?.let { p ->
                p.copy(recommendations = p.recommendations.map { it.copy(notSuitableAt = null, doneAt = null) })
            },
        )
        return CanonicalJson.encode(json.encodeToJsonElement(DaySummary.serializer(), unmarked))
    }

    /** SHA-256 канонических байтов в нижнем регистре hex. */
    fun sha256Hex(summary: DaySummary): String = sha256Hex(bytes(summary))

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
