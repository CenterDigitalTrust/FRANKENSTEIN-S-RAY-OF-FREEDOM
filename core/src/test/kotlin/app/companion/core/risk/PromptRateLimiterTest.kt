package app.companion.core.risk

import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class PromptRateLimiterTest : StringSpec({
    val t0 = Instant.ofEpochSecond(1_700_000_000)
    fun at(s: Long) = t0.plusSeconds(s)
    val s01 = ScenarioId("S01")
    val s02 = ScenarioId("S02")
    val allowed = RateDecision.Allowed
    fun suppressed(r: SuppressionReason) = RateDecision.Suppressed(r)

    "same scenario is suppressed for 600 s after completion" {
        val rl = PromptRateLimiter()
        rl.check(s01, Level.YELLOW, at(0)) shouldBe allowed
        rl.onCompleted(s01, Level.YELLOW, at(0))
        rl.check(s01, Level.YELLOW, at(599)) shouldBe suppressed(SuppressionReason.SCENARIO_REPEAT)
        rl.check(s02, Level.YELLOW, at(10)) shouldBe allowed
        rl.check(s01, Level.YELLOW, at(600)) shouldBe allowed
    }

    "not-spoken prompts are not counted" {
        val rl = PromptRateLimiter()
        // check without onCompleted models «не произнесено»
        rl.check(s01, Level.ORANGE, at(0)) shouldBe allowed
        rl.check(s01, Level.ORANGE, at(5)) shouldBe allowed
    }

    "at most 6 completed prompts below red in a sliding hour" {
        val rl = PromptRateLimiter()
        (0 until 6).forEach { i -> rl.onCompleted(ScenarioId("S1$i"), Level.GREEN, at(i * 60L)) }
        rl.check(s01, Level.GREEN, at(3599)) shouldBe suppressed(SuppressionReason.HOURLY_LIMIT)
        // first completion (t=0) leaves the window at t=3600
        rl.check(s01, Level.GREEN, at(3600)) shouldBe allowed
    }

    "dismissal within 30 s blocks the scenario for 1800 s" {
        val rl = PromptRateLimiter()
        rl.onCompleted(s01, Level.YELLOW, at(0))
        rl.onDismissed(s01, at(30)) shouldBe true
        rl.check(s01, Level.YELLOW, at(1829)) shouldBe suppressed(SuppressionReason.USER_DISMISSED)
        rl.check(s01, Level.YELLOW, at(1830)) shouldBe allowed
    }

    "dismissal later than 30 s or without a prompt is ignored" {
        val rl = PromptRateLimiter()
        rl.onDismissed(s01, at(0)) shouldBe false
        rl.onCompleted(s01, Level.YELLOW, at(0))
        rl.onDismissed(s01, at(31)) shouldBe false
        rl.check(s01, Level.YELLOW, at(600)) shouldBe allowed
        rl.canDismiss(at(0), at(30)) shouldBe true
        rl.canDismiss(at(0), at(31)) shouldBe false
    }

    "red level is always allowed and not counted" {
        val rl = PromptRateLimiter()
        (0 until 6).forEach { i -> rl.onCompleted(ScenarioId("S1$i"), Level.YELLOW, at(i.toLong())) }
        rl.onCompleted(s01, Level.RED, at(10))
        rl.check(s01, Level.RED, at(11)) shouldBe allowed
        rl.check(ScenarioId("S10"), Level.RED, at(12)) shouldBe allowed
        rl.onDismissed(s01, at(12)) shouldBe false
        rl.check(s02, Level.YELLOW, at(3599)) shouldBe suppressed(SuppressionReason.HOURLY_LIMIT)
        rl.check(s02, Level.YELLOW, at(3600)) shouldBe allowed
    }
})
