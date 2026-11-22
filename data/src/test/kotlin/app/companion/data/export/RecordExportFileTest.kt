package app.companion.data.export

import app.companion.core.escalation.ContactRole
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.DaySummary
import app.companion.core.record.DaySummaryRecord
import app.companion.core.record.DialogueTurn
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecommendationRecord
import app.companion.core.record.RecordCodec
import app.companion.core.record.RecordId
import app.companion.core.record.SessionRecord
import app.companion.core.record.Speaker
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TomorrowPlanRecord
import app.companion.core.record.TurnType
import app.companion.core.signing.DaySummaryCanonicalizer
import app.companion.core.signing.SignatureVerifier
import app.companion.core.signing.SignedSummary
import app.companion.core.time.Timestamp
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RecordExportFileTest {

    private val keys: KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()
    private val exportedAt = Timestamp(1_738_356_300, "Europe/Kyiv")

    @Test
    fun containsOnlyGivenRecordsInOrderAndDecodesBack() {
        val records = listOf(evening("e1", signed = true), active("a1"), evening("e2", signed = false))
        val doc = parse(RecordExportFile.encode(records, keys.public.encoded, exportedAt))

        assertEquals(RecordExportFile.FORMAT, doc.getValue("format").jsonPrimitive.content)
        assertEquals(RecordExportFile.VERSION, doc.getValue("version").jsonPrimitive.int)
        val decoded = doc.getValue("records").jsonArray.map { entry ->
            val record = entry.jsonObject.getValue("record")
            RecordCodec.decode(record.toString().toByteArray(Charsets.UTF_8))
        }
        assertEquals(records, decoded)
    }

    @Test
    fun signedSummaryIsVerifiableFromFileAlone() {
        val record = evening("e1", signed = true)
        val doc = parse(RecordExportFile.encode(listOf(record), keys.public.encoded, exportedAt))

        val verification = doc.getValue("verification").jsonObject
        assertEquals("SHA256withECDSA", verification.getValue("signatureAlgorithm").jsonPrimitive.content)
        val keyBytes = Base64.getDecoder().decode(verification.getValue("publicKeyX509B64").jsonPrimitive.content)
        assertArrayEquals(keys.public.encoded, keyBytes)

        val summary = doc.getValue("records").jsonArray.single().jsonObject.getValue("summaryVerification").jsonObject
        assertTrue(summary.getValue("signed").jsonPrimitive.boolean)
        val canonical = summary.getValue("canonicalSummary").jsonPrimitive.content.toByteArray(Charsets.UTF_8)
        val hashHex = summary.getValue("hashHex").jsonPrimitive.content
        assertEquals(hex(MessageDigest.getInstance("SHA-256").digest(canonical)), hashHex)

        // Проверка только средствами JCA, без классов приложения.
        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
        val ok = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(canonical)
            verify(Base64.getDecoder().decode(summary.getValue("signatureB64").jsonPrimitive.content))
        }
        assertTrue(ok)
    }

    @Test
    fun unsignedAndActiveRecordsDoNotNeedPublicKey() {
        val records = listOf(active("a1"), evening("e2", signed = false), evening("e3", signed = false, summary = false))
        assertFalse(RecordExportFile.needsPublicKey(records))
        assertTrue(RecordExportFile.needsPublicKey(records + evening("e1", signed = true)))

        val entries = parse(RecordExportFile.encode(records, null, exportedAt)).getValue("records").jsonArray
        assertEquals(JsonNull, entries[0].jsonObject.getValue("summaryVerification"))
        val unsigned = entries[1].jsonObject.getValue("summaryVerification").jsonObject
        assertFalse(unsigned.getValue("signed").jsonPrimitive.boolean)
        assertFalse(unsigned.containsKey("signatureB64"))
        assertEquals(JsonNull, entries[2].jsonObject.getValue("summaryVerification"))
    }

    @Test
    fun emptySelectionIsRejected() {
        try {
            RecordExportFile.encode(emptyList(), null, exportedAt)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // Экспорт без выбора недоступен (15.7).
        }
    }

    @Test
    fun fileNameUsesExportTimeInItsZone() {
        // 2025-01-31T20:45:00Z = 22:45 в Киеве (UTC+2).
        assertEquals("companion-records-20250131-224500.json", RecordExportFile.fileName(exportedAt))
    }

    private fun parse(bytes: ByteArray): JsonObject =
        Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject

    private fun ts(s: Long) = Timestamp(s, "Europe/Kyiv")

    private fun active(id: String): SessionRecord = ActiveSessionRecord(
        id = RecordId(id),
        startedAt = ts(1_000),
        endedAt = ts(2_000),
        closeReason = CloseReason.USER_STOP,
        pauses = emptyList(),
        triggers = emptyList(),
        agenda = emptyList(),
        replacements = emptyList(),
        escalations = emptyList(),
        positiveCount = 2,
    )

    private fun evening(id: String, signed: Boolean, summary: Boolean = true): SessionRecord {
        val plan = TomorrowPlanRecord(
            recommendations = listOf(RecommendationRecord("r1", "Позвонить наставнику", null, ts(3_500))),
            callRole = ContactRole.CURATOR,
            avoid = listOf("Старый двор"),
            source = TextSourceEvening.BASE_MODE,
        )
        val day = DaySummary(DayRating.Value(4), listOf("Пришёл вовремя"), listOf("Спор в очереди"), plan)
        return EveningRecord(
            id = RecordId(id),
            startedAt = ts(3_000),
            endedAt = ts(3_400),
            closeReason = CloseReason.DIALOGUE_COMPLETED,
            rating = DayRating.Value(4),
            turns = listOf(DialogueTurn(ts(3_010), Speaker.USER, TurnType.ANSWER, "Всё спокойно", false, TextSourceEvening.USER)),
            situations = emptyList(),
            positiveCount = 4,
            remarkCount = 1,
            replacements = emptyList(),
            escalations = emptyList(),
            plan = plan,
            summary = if (!summary) null else DaySummaryRecord(day, if (signed) sign(day) else null, unsigned = !signed),
        )
    }

    private fun sign(day: DaySummary): SignedSummary {
        val bytes = DaySummaryCanonicalizer.bytes(day)
        val signature = Signature.getInstance(SignatureVerifier.ALGORITHM).run {
            initSign(keys.private)
            update(bytes)
            sign()
        }
        return SignedSummary(DaySummaryCanonicalizer.sha256Hex(bytes), Base64.getEncoder().encodeToString(signature), ts(3_401))
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
