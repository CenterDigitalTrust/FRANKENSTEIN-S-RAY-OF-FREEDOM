package app.companion.core.signing

import app.companion.core.SoftwareEcSigner
import app.companion.core.escalation.ContactRole
import app.companion.core.record.DayRating
import app.companion.core.record.DaySummary
import app.companion.core.record.RecommendationRecord
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TomorrowPlanRecord
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

class SummarySigningTest : StringSpec({
    val summary = DaySummary(
        rating = DayRating.Value(4),
        wentWell = listOf("Позвонил куратору", "Ушёл из компании вовремя"),
        difficult = listOf("Спор в магазине"),
        plan = TomorrowPlanRecord(
            recommendations = listOf(
                RecommendationRecord("r1", "Выйти на прогулку утром", null, null),
                RecommendationRecord("r2", "Позвонить брату", null, null),
            ),
            callRole = ContactRole.TRUSTED_PERSON,
            avoid = listOf("Бар на углу"),
            source = TextSourceEvening.BASE_MODE,
        ),
    )
    val verifier = SignatureVerifier()

    fun parse(s: String): JsonElement = Json.parseToJsonElement(s)

    "canonical form does not depend on key order or whitespace" {
        val a = CanonicalJson.encodeToString(parse("""{"b": 1, "a": {"y": [1, 2.50], "x": "t"}, "c": null}"""))
        val b = CanonicalJson.encodeToString(parse("""{"c":null,"a":{"x":"t","y":[1,2.5]},"b":1}"""))
        a shouldBe b
        a shouldBe """{"a":{"x":"t","y":[1,2.5]},"b":1,"c":null}"""
    }

    "canonical strings are NFC, escaped, numbers without exponent" {
        // "и" + combining breve (U+0306) → "й" в NFC.
        CanonicalJson.encodeToString(parse("\"\\u0438\\u0306\"")) shouldBe "\"\u0439\""
        CanonicalJson.encodeToString(parse("\"a\\\"b\\n\\u0001\"")) shouldBe "\"a\\\"b\\n\\u0001\""
        CanonicalJson.encodeToString(parse("[1e3, -0.0, true, 1.0]")) shouldBe "[1000,0,true,1]"
    }

    "sign then verify gives CONFIRMED and hash matches canonical bytes" {
        val signer = SoftwareEcSigner()
        val signed = signer.sign(summary).getOrThrow()
        signed.hashHex shouldBe DaySummaryCanonicalizer.sha256Hex(summary)
        verifier.verify(summary, signed, signer.publicKeyX509()) shouldBe IntegrityResult.CONFIRMED
    }

    "changing any field gives BROKEN" {
        val signer = SoftwareEcSigner()
        val signed = signer.sign(summary).getOrThrow()
        val plan = summary.plan!!
        val changed = listOf(
            summary.copy(rating = DayRating.Value(3)),
            summary.copy(rating = DayRating.NotSet),
            summary.copy(wentWell = listOf("Позвонил куратору", "Ушёл из компании поздно")),
            summary.copy(difficult = emptyList()),
            summary.copy(plan = plan.copy(recommendations = listOf(plan.recommendations[0], plan.recommendations[1].copy(text = "Позвонить сестре")))),
            summary.copy(plan = plan.copy(avoid = listOf("Бар напротив"))),
            summary.copy(plan = plan.copy(callRole = ContactRole.CURATOR)),
            summary.copy(plan = null),
        )
        changed.forEach { verifier.verify(it, signed, signer.publicKeyX509()) shouldBe IntegrityResult.BROKEN }
    }

    "tampered hash, signature or foreign key gives BROKEN" {
        val signer = SoftwareEcSigner()
        val signed = signer.sign(summary).getOrThrow()
        verifier.verify(summary, signed.copy(hashHex = "0".repeat(64)), signer.publicKeyX509()) shouldBe IntegrityResult.BROKEN
        verifier.verify(summary, signed.copy(signatureB64 = "AAAA"), signer.publicKeyX509()) shouldBe IntegrityResult.BROKEN
        verifier.verify(summary, signed, SoftwareEcSigner().publicKeyX509()) shouldBe IntegrityResult.BROKEN
        verifier.verify(summary, signed, byteArrayOf(1, 2, 3)) shouldBe IntegrityResult.BROKEN
    }

    "recommendation marks set after signing do not break integrity" {
        val signer = SoftwareEcSigner()
        val signed = signer.sign(summary).getOrThrow()
        val plan = summary.plan!!
        val marked = summary.copy(
            plan = plan.copy(recommendations = plan.recommendations.map { it.copy(doneAt = Timestamp(2_000L, "Europe/Kyiv")) }),
        )
        verifier.verify(marked, signed, signer.publicKeyX509()) shouldBe IntegrityResult.CONFIRMED
    }

    "signer failure is a typed failure (21.5)" {
        val signer = SoftwareEcSigner(failWith = SigningFailure.Reason.KEY_UNAVAILABLE)
        val failure = signer.sign(summary).exceptionOrNull()
        failure.shouldBeInstanceOf<SigningFailure>()
        failure.reason shouldBe SigningFailure.Reason.KEY_UNAVAILABLE
    }
})
