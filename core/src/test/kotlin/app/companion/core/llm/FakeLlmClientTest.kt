package app.companion.core.llm

import app.companion.core.FakeLlmClient
import app.companion.core.LlmBehavior
import app.companion.core.gen.forbiddenExpressions
import app.companion.core.gen.llmBehavior
import app.companion.core.lang.realPacks
import app.companion.core.model.AddressForm
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.take
import kotlinx.coroutines.withTimeoutOrNull

private fun payload(task: LlmTask, text: String? = null) = LlmPayload(
    task = task,
    language = "ru",
    addressForm = AddressForm.INFORMAL,
    rules = CommunicationRules(actions = listOf("позвонить"), supports = listOf("куратор"), requireAssumption = true),
    userText = text,
)

class FakeLlmClientTest : StringSpec({
    "scripted text is returned and payloads are logged in order" {
        val fake = FakeLlmClient().enqueue(LlmBehavior.Text("Похоже, стоит позвонить."))
        val p1 = payload(LlmTask.DAYTIME_PROMPT)
        val p2 = payload(LlmTask.SITUATION_ANALYSIS, "мой текст")
        fake.daytimePrompt(p1) shouldBe LlmResult.Ok(DaytimeReply("Похоже, стоит позвонить."))
        // Очередь пуста: поведение по умолчанию — Базовый_режим NO_KEY.
        fake.analyzeSituation(p2) shouldBe LlmResult.BaseModeRequired(BaseModeReason.NO_KEY)
        fake.payloads shouldContainExactly listOf(p1, p2)
    }

    "explicit DTO reply, base mode reason and forbidden content" {
        val plan = PlanReply(listOf(PlannedRecommendation("шаг", "S02")), app.companion.core.escalation.ContactRole.TRUSTED_PERSON, emptyList())
        val fake = FakeLlmClient().enqueue(
            LlmBehavior.Reply(plan),
            LlmBehavior.BaseMode(BaseModeReason.TIMEOUT),
            LlmBehavior.Forbidden("тебе ничего не будет"),
        )
        fake.planTomorrow(payload(LlmTask.PLAN_TOMORROW)) shouldBe LlmResult.Ok(plan)
        fake.eveningTurn(payload(LlmTask.EVENING_TURN)) shouldBe LlmResult.BaseModeRequired(BaseModeReason.TIMEOUT)
        val r = fake.eveningTurn(payload(LlmTask.EVENING_TURN)).shouldBeInstanceOf<LlmResult.Ok<EveningTurnReply>>()
        r.value.text shouldContain "тебе ничего не будет"
    }

    "error behaviour throws and is still logged" {
        val fake = FakeLlmClient(default = LlmBehavior.Fail(IllegalArgumentException("boom")))
        shouldThrow<IllegalArgumentException> { fake.daytimePrompt(payload(LlmTask.DAYTIME_PROMPT)) }
        fake.payloads.size shouldBe 1
    }

    "delay behaviour lets caller timeouts fire" {
        val fake = FakeLlmClient(default = LlmBehavior.Delay(500, LlmBehavior.Text("поздно")))
        withTimeoutOrNull(50) { fake.daytimePrompt(payload(LlmTask.DAYTIME_PROMPT)) } shouldBe null
        val fast = FakeLlmClient(default = LlmBehavior.Delay(10, LlmBehavior.Text("вовремя")))
        withTimeoutOrNull(1_000) { fast.daytimePrompt(payload(LlmTask.DAYTIME_PROMPT)) } shouldBe LlmResult.Ok(DaytimeReply("вовремя"))
    }

    "llmBehavior generator yields forbidden responses from lang packs" {
        val forbidden = forbiddenExpressions(realPacks().values)
        val sample = Arb.llmBehavior(forbidden).take(300).toList()
        fun LlmBehavior.inner(): LlmBehavior = if (this is LlmBehavior.Delay) then.inner() else this
        val forbiddenHits = sample.map { it.inner() }.filterIsInstance<LlmBehavior.Forbidden>()
        (forbiddenHits.isNotEmpty()) shouldBe true
        forbiddenHits.forEach { (it.expression in forbidden) shouldBe true; it.text shouldContain it.expression }
        sample.any { it is LlmBehavior.Delay } shouldBe true
    }
})
