package app.companion.core.scenario

import app.companion.core.lang.ForbiddenCategory
import app.companion.core.lang.realPacks
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

private val scenariosDir = File(System.getProperty("companion.scenariosDir") ?: "../scenarios")
private val configDir = File(System.getProperty("companion.configDir") ?: "../config")

private fun realFiles(): List<ScenarioFile> = scenariosDir.listFiles().orEmpty().filter { it.isFile }
    .map { ScenarioFile(it.name, it.readText(Charsets.UTF_8)) }

private val REQUIRED = setOf(Language.UK, Language.RU, Language.EN)

private fun parser() = ScenarioParser(
    requiredLanguages = REQUIRED,
    languagePacks = realPacks(),
    allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
    knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
)

private val S02: JsonObject by lazy {
    Json.parseToJsonElement(File(scenariosDir, "S02-alcohol.json").readText(Charsets.UTF_8)) as JsonObject
}

/** Заменяет (или удаляет при null) значение по пути из ключей объектов. */
private fun JsonElement.set(path: List<String>, value: JsonElement?): JsonElement {
    val obj = this as JsonObject
    val key = path.first()
    val map = obj.toMutableMap()
    if (path.size == 1) {
        if (value == null) map.remove(key) else map[key] = value
    } else {
        map[key] = map.getValue(key).set(path.drop(1), value)
    }
    return JsonObject(map)
}

private fun s02(vararg edits: Pair<String, JsonElement?>): String =
    edits.fold(S02 as JsonElement) { acc, (path, v) -> acc.set(path.split('.'), v) }.toString()

private fun str(s: String) = JsonPrimitive(s)
private fun json(s: String) = Json.parseToJsonElement(s)

private fun parseOne(content: String, name: String = "S02-test.json") = parser().parse(listOf(ScenarioFile(name, content)))

class ScenarioParserTest : StringSpec({
    "all 14 real scenarios load without errors" {
        val result = parser().parse(realFiles())
        result.errors.shouldBeEmpty()
        result.scenarios.map { it.id.value } shouldContainExactly (1..14).map { "S%02d".format(it) }
        val byId = result.scenarios.associateBy { it.id.value }
        listOf("S01", "S07", "S08", "S09", "S13").forEach { byId.getValue(it).baseLevel shouldBe Level.YELLOW }
        listOf("S02", "S06", "S10").forEach { byId.getValue(it).elevation?.level shouldBe Level.ORANGE }
        listOf("S03", "S04", "S05").forEach { byId.getValue(it).baseLevel shouldBe Level.ORANGE }
        listOf("S11", "S12").forEach { byId.getValue(it).baseLevel shouldBe Level.RED }
        byId.getValue("S14").baseLevel shouldBe Level.GREEN
        val s11 = byId.getValue("S11")
        s11.staticPromptWithoutHelpline.shouldNotBeNull()[Language.RU]!!.formal shouldBe "Я рядом. Позвоните близкому человеку прямо сейчас."
        s11.staticPrompt.getValue(Language.EN).informal shouldContain "{helpline_number}"
        byId.getValue("S02").staticPromptWithoutHelpline shouldBe null
    }

    "syntax error is reported with file name, other files still load" {
        val result = parser().parse(listOf(ScenarioFile("bad.json", "{ \"id\": "), ScenarioFile("S02.json", s02())))
        result.scenarios.map { it.id } shouldContainExactly listOf(ScenarioId("S02"))
        result.errors shouldHaveSize 1
        result.errors[0].shouldBeInstanceOf<ScenarioError.Syntax>().fileName shouldBe "bad.json"
    }

    "wrong field type is a syntax error that keeps the id" {
        val e = parseOne(s02("escalation" to str("yes"))).errors.single()
        e.shouldBeInstanceOf<ScenarioError.Syntax>().scenarioId shouldBe "S02"
    }

    "missing required field names the field and id" {
        val result = parseOne(s02("safeAction" to null))
        result.scenarios.shouldBeEmpty()
        result.errors shouldContainExactly listOf(ScenarioError.MissingField("S02-test.json", "S02", "safeAction"))
    }

    "bad id and missing id" {
        parseOne(s02("id" to str("X2"))).errors.single().shouldBeInstanceOf<ScenarioError.OutOfBounds>().field shouldBe "id"
        parseOne(s02("id" to null)).errors shouldContain ScenarioError.MissingField("S02-test.json", null, "id")
    }

    "missing translation for a required language" {
        parseOne(s02("name" to json("""{"uk":"А","ru":"А"}"""))).errors shouldContainExactly
            listOf(ScenarioError.MissingTranslation("S02-test.json", "S02", "name", Language.EN))
    }

    "uk and ru prompts require the formal form" {
        parseOne(s02("staticPrompt.uk.formal" to null)).errors shouldContainExactly
            listOf(ScenarioError.MissingField("S02-test.json", "S02", "staticPrompt.uk.formal"))
    }

    "out of bounds: long name, three sentences, too many questions" {
        val long = "а".repeat(101)
        parseOne(s02("name.ru" to str(long))).errors.single()
            .shouldBeInstanceOf<ScenarioError.OutOfBounds>().field shouldBe "name.ru"
        parseOne(s02("staticPrompt.en.informal" to str("Stop. Breathe. Leave."))).errors.single()
            .shouldBeInstanceOf<ScenarioError.OutOfBounds>().field shouldBe "staticPrompt.en.informal"
        parseOne(s02("eveningQuestions.en" to json("""["a?","b?","c?","d?","e?","f?"]"""))).errors.single()
            .shouldBeInstanceOf<ScenarioError.OutOfBounds>().field shouldBe "eveningQuestions.en"
        parseOne(s02("sources" to json("""["unknown-source"]"""))).errors.single()
            .shouldBeInstanceOf<ScenarioError.OutOfBounds>().field shouldBe "sources[0]"
    }

    "elevation must be higher and use listed signs" {
        parseOne(s02("elevation.level" to str("YELLOW"))).errors.single().shouldBeInstanceOf<ScenarioError.InvalidElevation>()
        parseOne(s02("elevation.elevatingSigns" to json("[]"))).errors.single().shouldBeInstanceOf<ScenarioError.InvalidElevation>()
        parseOne(s02("elevation.elevatingSigns" to json("""["no_such_sign"]"""))).errors.single()
            .shouldBeInstanceOf<ScenarioError.InvalidElevation>().scenarioId shouldBe "S02"
    }

    "red level requires escalation" {
        parseOne(s02("elevation.level" to str("RED"), "escalation" to JsonPrimitive(false))).errors shouldContainExactly
            listOf(ScenarioError.RedWithoutEscalation("S02-test.json", "S02"))
    }

    "forbidden expression of the prompt language is rejected" {
        val phrase = realPacks().getValue(Language.RU).lists.forbidden.getValue(ForbiddenCategory.LEGAL_GUARANTEE).first()
        val e = parseOne(s02("staticPrompt.ru.informal" to str("Сейчас $phrase."))).errors
            .filterIsInstance<ScenarioError.ForbiddenInPrompt>().single()
        e.language shouldBe Language.RU
        e.category shouldBe ForbiddenCategory.LEGAL_GUARANTEE
        e.scenarioId shouldBe "S02"
    }

    "only approved substitutions; none in the prompt without helpline" {
        parseOne(s02("staticPrompt.en.informal" to str("Call {friend_number}."))).errors shouldContainExactly listOf(
            ScenarioError.UnknownSubstitution("S02-test.json", "S02", Language.EN, "friend_number", "staticPrompt.en.informal"),
        )
        parseOne(s02("staticPrompt.en.informal" to str("Call the helpline at {helpline_number}."))).errors.shouldBeEmpty()
        val without = json("""{"uk":{"informal":"Піди.","formal":"Підіть."},"ru":{"informal":"Уйди.","formal":"Уйдите."},"en":{"informal":"Call {helpline_number}."}}""")
        parseOne(s02("staticPromptWithoutHelpline" to without)).errors.single()
            .shouldBeInstanceOf<ScenarioError.UnknownSubstitution>().field shouldBe "staticPromptWithoutHelpline.en.informal"
    }

    "assumption markers are not required in static prompts" {
        parseOne(s02("staticPrompt.en.informal" to str("Leave now."))).errors.shouldBeEmpty()
    }

    "duplicate id: first file by name wins" {
        val other = s02("name.en" to str("Second"))
        val result = parser().parse(listOf(ScenarioFile("b.json", other), ScenarioFile("a.json", s02())))
        result.scenarios.single().name.getValue(Language.EN) shouldBe "Alcohol"
        result.errors shouldContainExactly listOf(ScenarioError.DuplicateId("b.json", "S02", listOf("a.json", "b.json")))
    }

    "in-memory library sorts by id and finds by id" {
        val result = parser().parse(realFiles())
        val library = InMemoryScenarioLibrary.from(result)
        library.scenarios.map { it.id.value } shouldBe library.scenarios.map { it.id.value }.sorted()
        library.byId(ScenarioId("S11"))?.escalation shouldBe true
        library.byId(ScenarioId("S99")) shouldBe null
        library.usedBuiltIn shouldBe false
    }
})
