package app.companion.data.export

import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordCodec
import app.companion.core.record.SessionRecord
import app.companion.core.signing.DaySummaryCanonicalizer
import app.companion.core.signing.SignatureVerifier
import app.companion.core.signing.SignedSummary
import app.companion.core.time.Timestamp
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Содержимое файла экспорта (15.7): незашифрованный JSON UTF-8, который читается без Companion_App.
 *
 * Файл содержит только переданные записи в формате [RecordCodec], а для записей вечера с подписанным
 * Итогом_дня — канонические байты Итога_дня (строкой), хеш SHA-256, подпись `SHA256withECDSA` и время подписи.
 * Открытый ключ (X.509 SubjectPublicKeyInfo, Base64) один на файл. Проверка вне приложения:
 * SHA-256 от UTF-8 строки `canonicalSummary` равен `hashHex`, подпись `signatureB64` проверяется над теми же
 * байтами открытым ключом.
 *
 * API_ключа в модели записи нет (14.5), а других источников данных у файла нет, поэтому ключ в экспорт не попадает (16.3).
 */
object RecordExportFile {
    const val FORMAT = "companion-session-records"
    const val VERSION = 1
    const val MIME_TYPE = "application/json"
    const val HASH_ALGORITHM = "SHA-256"
    const val PUBLIC_KEY_FORMAT = "X.509 SubjectPublicKeyInfo, Base64"

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    private val fileTime = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /** true, если среди [records] есть подписанный Итог_дня и для его проверки нужен открытый ключ. */
    fun needsPublicKey(records: List<SessionRecord>): Boolean = records.any { signatureOf(it) != null }

    /**
     * JSON-файл с [records] в переданном порядке. [publicKeyX509] — `null`, если ключ недоступен или не нужен.
     * @throws IllegalArgumentException если [records] пуст: экспорт без выбора недоступен (15.7).
     */
    fun encode(records: List<SessionRecord>, publicKeyX509: ByteArray?, exportedAt: Timestamp): ByteArray {
        require(records.isNotEmpty()) { "nothing selected for export" }
        val document = buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("exportedAt", json.encodeToJsonElement(Timestamp.serializer(), exportedAt))
            put(
                "verification",
                buildJsonObject {
                    put("hashAlgorithm", HASH_ALGORITHM)
                    put("signatureAlgorithm", SignatureVerifier.ALGORITHM)
                    put("publicKeyFormat", PUBLIC_KEY_FORMAT)
                    put("publicKeyX509B64", publicKeyX509?.let { Base64.getEncoder().encodeToString(it) })
                },
            )
            putJsonArray("records") {
                records.forEach { add(entryOf(it)) }
            }
        }
        return json.encodeToString(JsonElement.serializer(), document).toByteArray(Charsets.UTF_8)
    }

    /** Имя файла по времени экспорта в его часовом поясе, например `companion-records-20250131-214500.json`. */
    fun fileName(exportedAt: Timestamp): String {
        val local = ZonedDateTime.ofInstant(exportedAt.toInstant(), exportedAt.zone())
        return "companion-records-${fileTime.format(local)}.json"
    }

    private fun entryOf(record: SessionRecord): JsonObject = buildJsonObject {
        // Та же сериализация, что и в хранилище: поле "kind" различает "active" и "evening".
        put("record", json.parseToJsonElement(RecordCodec.encode(record).toString(Charsets.UTF_8)))
        put("summaryVerification", summaryVerificationOf(record))
    }

    /** Данные проверки Итога_дня; `null` у записи Активной_сессии и у записи вечера без Итога_дня. */
    private fun summaryVerificationOf(record: SessionRecord): JsonElement {
        val summary = (record as? EveningRecord)?.summary ?: return JsonNull
        val signed = summary.signature
        return buildJsonObject {
            put("signed", signed != null)
            if (signed != null) {
                put("canonicalSummary", DaySummaryCanonicalizer.bytes(summary.summary).toString(Charsets.UTF_8))
                put("hashHex", signed.hashHex)
                put("signatureB64", signed.signatureB64)
                put("signedAt", json.encodeToJsonElement(Timestamp.serializer(), signed.signedAt))
            }
        }
    }

    private fun signatureOf(record: SessionRecord): SignedSummary? = (record as? EveningRecord)?.summary?.signature
}
