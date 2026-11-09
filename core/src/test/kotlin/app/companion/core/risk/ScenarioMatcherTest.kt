package app.companion.core.risk

import app.companion.core.lang.realPacks
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.SignId
import app.companion.core.scenario.InMemoryScenarioLibrary
import app.companion.core.scenario.ScenarioFile
import app.companion.core.scenario.ScenarioParser
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File

private val scenariosDir = File(System.getProperty("companion.scenariosDir") ?: "../scenarios")
private val configDir = File(System.getProperty("companion.configDir") ?: "../config")

private fun realLibrary(): InMemoryScenarioLibrary {
    val parser = ScenarioParser(
        requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
        languagePacks = realPacks(),
        allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
        knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
    )
    val result = parser.parse(
        scenariosDir.listFiles().orEmpty().filter { it.isFile }.map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) },
    )
    result.errors.shouldBeEmpty()
    return InMemoryScenarioLibrary.from(result)
}

private fun signs(vararg ids: String) = ids.map(::SignId).toSet()

class ScenarioMatcherTest : StringSpec({
    val matcher = ScenarioMatcher(realLibrary())

    fun check(signSet: Set<SignId>, id: String, level: Level) {
        val m = matcher.select(signSet).shouldNotBeNull()
        m.scenario.id.value shouldBe id
        m.level shouldBe level
    }

    "elevating sign raises the level" { check(signs("drink_offer"), "S02", Level.ORANGE) }
    "non-elevating sign gives the base level" { check(signs("bar_nearby"), "S02", Level.YELLOW) }
    "danger signal selects S11 red" { check(signs("danger_signal"), "S11", Level.RED) }
    "equal levels: the smallest id wins" { check(signs("loud_voices", "drink_offer"), "S02", Level.ORANGE) }
    "the highest level wins" { check(signs("bar_nearby", "loud_voices"), "S04", Level.ORANGE) }
    "positive sign selects S14 green" { check(signs("refused_offer"), "S14", Level.GREEN) }

    "matched signs are those of the selected scenario" {
        matcher.select(signs("bar_nearby", "drink_offer", "loud_voices"))!!.matchedSigns shouldBe signs("bar_nearby", "drink_offer")
    }

    "no match gives null" {
        matcher.select(signs("unknown_sign")).shouldBeNull()
        matcher.select(emptySet()).shouldBeNull()
    }

    "result does not depend on sign order" {
        val ids = listOf("loud_voices", "drink_offer", "bar_nearby", "refused_offer")
        val expected = matcher.select(ids.map(::SignId).toSet())
        listOf(ids.reversed(), ids.shuffled(java.util.Random(1)), ids.sorted()).forEach {
            matcher.select(it.map(::SignId).toCollection(LinkedHashSet())) shouldBe expected
        }
    }
})
