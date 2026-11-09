package app.companion.core.model

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json

class ModelTest : StringSpec({
    "Level rank orders GREEN < YELLOW < ORANGE < RED" {
        Level.entries.sortedBy { it.rank } shouldBe listOf(Level.GREEN, Level.YELLOW, Level.ORANGE, Level.RED)
        Level.entries.map { it.rank } shouldBe listOf(0, 1, 2, 3)
    }

    "PromptVariants picks variant by address form, falls back to informal" {
        PromptVariants("ты", "вы").forForm(AddressForm.FORMAL) shouldBe "вы"
        PromptVariants("ты", "вы").forForm(AddressForm.INFORMAL) shouldBe "ты"
        PromptVariants("you", null).forForm(AddressForm.FORMAL) shouldBe "you"
    }

    "Value classes serialize as plain strings" {
        Json.encodeToString(Language.serializer(), Language.UK) shouldBe "\"uk\""
        Json.encodeToString(ScenarioId.serializer(), ScenarioId("S01")) shouldBe "\"S01\""
        Json.decodeFromString(SignId.serializer(), "\"drink_offer\"") shouldBe SignId("drink_offer")
    }
})
