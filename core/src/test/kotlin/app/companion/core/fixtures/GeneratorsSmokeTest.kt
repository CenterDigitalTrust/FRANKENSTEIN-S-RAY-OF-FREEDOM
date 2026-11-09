package app.companion.core.fixtures

import app.companion.core.FORMAL_REQUIRED
import app.companion.core.FakeClock
import app.companion.core.SUPPORTED_LANGUAGES
import app.companion.core.languagePack
import app.companion.core.library
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.timestamps
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.checkAll
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

private fun String.sentenceCount() = split(Regex("[.!?]+")).count { it.isNotBlank() }

private fun checkScenario(s: Scenario) {
    s.id.value.matches(Regex("""^S\d{2,3}$""")).shouldBeTrue()
    (s.signs.size in 1..50).shouldBeTrue()
    s.signs.map { it.id }.shouldBeUnique()
    s.elevation?.let { e ->
        (e.level.rank > s.baseLevel.rank).shouldBeTrue()
        e.elevatingSigns.isNotEmpty().shouldBeTrue()
        s.signs.map { it.id }.containsAll(e.elevatingSigns).shouldBeTrue()
    }
    if (s.baseLevel == Level.RED || s.elevation?.level == Level.RED) s.escalation shouldBe true
    for (lang in SUPPORTED_LANGUAGES) {
        val p = s.staticPrompt.getValue(lang)
        if (lang in FORMAL_REQUIRED) (p.formal != null).shouldBeTrue()
        listOfNotNull(p.informal, p.formal).forEach {
            (it.length in 1..300).shouldBeTrue()
            (it.sentenceCount() <= 2).shouldBeTrue()
        }
        (s.name.getValue(lang).length in 1..100).shouldBeTrue()
        (s.eveningQuestions.getValue(lang).size in 1..5).shouldBeTrue()
    }
    s.sources.isNotEmpty().shouldBeTrue()
}

class GeneratorsSmokeTest : StringSpec({
    "generated libraries satisfy 9.1 bounds" {
        checkAll(50, Arb.library()) { lib ->
            lib.map { it.id }.shouldBeUnique()
            lib.forEach(::checkScenario)
        }
    }

    "languagePack and timestamps are generated for the requested language and zone" {
        checkAll(20, Arb.languagePack(), Arb.timestamps(ZoneId.of("UTC"))) { pack, ts ->
            (pack.language in SUPPORTED_LANGUAGES).shouldBeTrue()
            ts.zoneId shouldBe "UTC"
        }
    }

    "FakeClock advances only on request" {
        val clock = FakeClock(Instant.ofEpochSecond(1_000), ZoneId.of("UTC"))
        clock.advance(Duration.ofSeconds(61))
        clock.timestamp().epochSeconds shouldBe 1_061
    }
})
