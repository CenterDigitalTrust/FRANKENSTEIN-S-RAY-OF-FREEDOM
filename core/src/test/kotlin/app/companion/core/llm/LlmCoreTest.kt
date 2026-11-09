package app.companion.core.llm

import app.companion.core.evening.AgendaItem
import app.companion.core.evening.Stage
import app.companion.core.lang.realPacks
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Language.Companion.EN
import app.companion.core.model.Language.Companion.RU
import app.companion.core.model.Language.Companion.UK
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.model.ScenarioId
import app.companion.core.model.Sign
import app.companion.core.model.SignId
import app.companion.core.risk.Match
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

private val scenario = Scenario(
    id = ScenarioId("S02"),
    name = mapOf(RU to "Предложение выпить", UK to "Пропозиція випити", EN to "Drink offer"),
    signs = listOf(
        Sign(SignId("drink_offer"), mapOf(RU to "предлагают выпить", UK to "пропонують випити", EN to "drink offered")),
        Sign(SignId("bar_nearby"), mapOf(RU to "рядом бар", UK to "поруч бар", EN to "bar nearby")),
    ),
    baseLevel = Level.YELLOW,
    elevation = null,
    staticPrompt = emptyMap(),
    safeAction = emptyMap(),
    safeInaction = emptyMap(),
    escalation = false,
    eveningQuestions = emptyMap(),
    sources = listOf("src"),
    riskFactors = emptyList(),
)

// 2024-05-01 18:07:00 UTC
private val at = Timestamp(1_714_586_820, "UTC")

class LlmCoreTest : StringSpec({
    val packs = realPacks()
    val builder = LlmRequestBuilder(packs)
    fun ctx(lang: Language, form: AddressForm = AddressForm.INFORMAL) = DialogueContext(lang, form, packs.getValue(lang))
    val agenda = listOf(AgendaItem(ScenarioId("S02"), "Предложение выпить", Level.ORANGE, listOf("предлагают выпить"), at, success = true))

    fun allPayloads(c: DialogueContext): List<LlmPayload> = listOf(
        builder.daytime(Match(scenario, Level.ORANGE, setOf(SignId("drink_offer"))), emptySet(), c, at),
        builder.eveningTurn(Stage.DIFFICULT, agenda, "мой текст", "сводка", c),
        builder.situation("мой текст", "сводка", c),
        builder.plan(agenda, "ответы", "сводка", c),
    )

    "payload JSON contains only allowlisted keys" {
        allPayloads(ctx(RU)).forEach { p ->
            val json = LlmJson.encodeToJsonElement(LlmPayload.serializer(), p).jsonObject
            (json.keys - LlmPayload.ALLOWED_KEYS).shouldBeEmpty()
            (json.getValue("rules").jsonObject.keys - LlmPayload.RULES_KEYS).shouldBeEmpty()
            json["agenda"]?.jsonArray?.forEach { item ->
                ((item as JsonObject).keys - LlmPayload.AGENDA_ITEM_KEYS).shouldBeEmpty()
            }
        }
    }

    "daytime payload carries scenario, level, sign labels, HH:MM and rules from the pack" {
        val p = builder.daytime(Match(scenario, Level.ORANGE, setOf(SignId("drink_offer"))), emptySet(), ctx(UK, AddressForm.FORMAL), at)
        p.task shouldBe LlmTask.DAYTIME_PROMPT
        p.scenarioId shouldBe "S02"
        p.scenarioName shouldBe "Пропозиція випити"
        p.signLabels shouldContainExactly listOf("пропонують випити")
        p.timeOfDay shouldBe "18:07"
        p.language shouldBe "uk"
        p.addressForm shouldBe AddressForm.FORMAL
        p.rules.maxSentences shouldBe 2
        p.rules.requireAssumption shouldBe true
        p.rules.actions.shouldNotBeEmpty()
        p.rules.supports.shouldNotBeEmpty()
        p.userText shouldBe null
    }

    "evening payload carries stage, agenda without success flag and truncated summary" {
        val p = builder.eveningTurn(Stage.QUESTIONS, agenda, "вопрос", "x".repeat(2500), ctx(RU))
        p.eveningStage shouldBe 4
        p.agenda shouldContainExactly listOf(AgendaItemPayload("S02", "Предложение выпить", Level.ORANGE, listOf("предлагают выпить"), "18:07"))
        p.historySummary!!.length shouldBe LlmPayload.MAX_HISTORY_SUMMARY
        p.userText shouldBe "вопрос"
    }

    "request builder sets 3 s day and 10 s evening timeouts" {
        LlmRequestBuilder.DAYTIME_TIMEOUT_MS shouldBe 3_000L
        LlmRequestBuilder.EVENING_TIMEOUT_MS shouldBe 10_000L
        builder.timeoutMillis(LlmTask.DAYTIME_PROMPT) shouldBe 3_000L
        listOf(LlmTask.EVENING_TURN, LlmTask.SITUATION_ANALYSIS, LlmTask.PLAN_TOMORROW).forEach {
            builder.timeoutMillis(it) shouldBe 10_000L
        }
    }

    "DisabledLlmClient returns BaseModeRequired for each task" {
        BaseModeReason.entries.forEach { reason ->
            val client = DisabledLlmClient(reason)
            val expected = LlmResult.BaseModeRequired(reason)
            val (d, e, s, pl) = allPayloads(ctx(EN))
            client.daytimePrompt(d) shouldBe expected
            client.eveningTurn(e) shouldBe expected
            client.analyzeSituation(s) shouldBe expected
            client.planTomorrow(pl) shouldBe expected
            client.mode.value shouldBe LlmMode.BaseMode(reason)
        }
    }

    "templates include the rules block and the target language and address form" {
        allPayloads(ctx(UK, AddressForm.FORMAL)).forEach { p ->
            val prompt = PromptTemplates.systemPrompt(p)
            prompt shouldContain "COMMON RULES"
            prompt shouldContain "Never accuse"
            prompt shouldContain "Never give legal guarantees"
            prompt shouldContain "Never diagnose"
            prompt shouldContain "Never advise hiding anything from supervision"
            prompt shouldContain "You do not decide punishment"
            prompt shouldContain "lawyer"
            prompt shouldContain "dangerSignal=true"
            prompt shouldContain "Reply ONLY in the language \"uk\" (Ukrainian)"
            prompt shouldContain "\"FORMAL\""
            prompt shouldContain p.rules.supports.first()
            prompt shouldContain PromptTemplates.template(p.task).lines().first().take(20)
            prompt shouldNotContain "{"+"actions}"
            prompt shouldNotContain "мой текст"
        }
        val ru = PromptTemplates.systemPrompt(allPayloads(ctx(RU))[0])
        ru shouldContain "\"ru\" (Russian)"
        ru shouldContain "\"INFORMAL\""
        ru shouldContain "S02 \"Предложение выпить\" (level ORANGE)"
        ru shouldContain "observed at 18:07"
    }
})
