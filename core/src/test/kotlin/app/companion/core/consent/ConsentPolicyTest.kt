package app.companion.core.consent

import app.companion.core.model.Language
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.serialization.json.Json

class ConsentPolicyTest : StringSpec({
    val version = "v2"
    val given = InformedConsent(Timestamp(1_000L, "Europe/Kyiv"), version, Language.UK)
    val valid = ConsentState(informed = given)

    "no consent: cannot start, must show screen" {
        ConsentPolicy.canStartSession(ConsentState.Initial, version) shouldBe false
        ConsentPolicy.mustShowConsentScreen(ConsentState.Initial, version) shouldBe true
    }

    "text version mismatch: consent not valid, must show screen (1.10)" {
        val old = valid.copy(informed = given.copy(textVersion = "v1"))
        ConsentPolicy.isValid(old, version) shouldBe false
        ConsentPolicy.canStartSession(old, version) shouldBe false
        ConsentPolicy.mustShowConsentScreen(old, version) shouldBe true
    }

    "valid consent with both toggles off by default: can start (1.11)" {
        valid.openAi shouldBe ToggleConsent.Off
        valid.curatorNotify shouldBe ToggleConsent.Off
        ConsentPolicy.canStartSession(valid, version) shouldBe true
        ConsentPolicy.mustShowConsentScreen(valid, version) shouldBe false
    }

    "revoked consent: cannot start (1.4)" {
        val revoked = valid.copy(revoked = true)
        ConsentPolicy.canStartSession(revoked, version) shouldBe false
        ConsentPolicy.mustShowConsentScreen(revoked, version) shouldBe true
    }

    "confirm button inactive without checkbox (1.3)" {
        ConsentPolicy.canConfirm(false) shouldBe false
        ConsentPolicy.canConfirm(true) shouldBe true
    }

    "toggle change applies to requests started more than 1 s later (1.13)" {
        val changed = Timestamp(2_000L, "UTC")
        val on = valid.copy(
            openAi = ToggleConsent(true, changed),
            curatorNotify = ToggleConsent(true, changed),
        )
        val within = Instant.ofEpochSecond(2_001L)
        val after = Instant.ofEpochSecond(2_001L, 1_000_000)
        ConsentPolicy.openAiAllowed(on, within) shouldBe false
        ConsentPolicy.openAiAllowed(on, after) shouldBe true
        ConsentPolicy.curatorNotifyAllowed(on, within) shouldBe false
        ConsentPolicy.curatorNotifyAllowed(on, after) shouldBe true

        val off = on.copy(openAi = ToggleConsent(false, Timestamp(3_000L, "UTC")))
        ConsentPolicy.openAiAllowed(off, Instant.ofEpochSecond(3_002L)) shouldBe false
        ConsentPolicy.openAiAllowed(ConsentState.Initial, after) shouldBe false
    }

    "toggles do not affect session start (1.11)" {
        val on = valid.copy(openAi = ToggleConsent(true, Timestamp(5L, "UTC")))
        ConsentPolicy.canStartSession(on, version) shouldBe true
    }

    "ConsentState JSON round-trips" {
        val state = valid.copy(openAi = ToggleConsent(true, Timestamp(5L, "UTC")), revoked = true)
        Json.decodeFromString(ConsentState.serializer(), Json.encodeToString(ConsentState.serializer(), state)) shouldBe state
    }
})
