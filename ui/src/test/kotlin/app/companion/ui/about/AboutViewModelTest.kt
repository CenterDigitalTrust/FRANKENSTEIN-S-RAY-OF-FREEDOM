package app.companion.ui.about

import app.companion.core.library
import app.companion.core.model.ReviewStatus
import app.companion.core.model.ScenarioId
import app.companion.core.scenario
import app.companion.core.scenario.InMemoryScenarioLibrary
import app.companion.core.scenario.ScenarioError
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.next
import io.kotest.property.checkAll

class AboutViewModelTest : FunSpec({

    fun scenarioWith(id: String, status: ReviewStatus) =
        Arb.scenario(ScenarioId(id)).next().copy(reviewStatus = status)

    val error = ScenarioError.MissingField("S09.json", "S09", "signs")

    test("counts draft and reviewed scenarios") {
        val lib = InMemoryScenarioLibrary(
            listOf(
                scenarioWith("S01", ReviewStatus.DRAFT),
                scenarioWith("S02", ReviewStatus.REVIEWED),
                scenarioWith("S03", ReviewStatus.DRAFT),
            ),
        )
        val s = AboutViewModel({ lib }).state.value
        s.draftCount shouldBe 2
        s.reviewedCount shouldBe 1
        s.totalCount shouldBe 3
    }

    test("release build hides load errors and the built-in flag") {
        val lib = InMemoryScenarioLibrary(listOf(scenarioWith("S01", ReviewStatus.DRAFT)), listOf(error), usedBuiltIn = true)
        val s = AboutViewModel({ lib }).state.value
        s.showDebug.shouldBeFalse()
        s.usedBuiltIn.shouldBeFalse()
        s.loadErrors.shouldBeEmpty()
    }

    test("debug build shows load errors with file name and field, and the built-in flag") {
        val lib = InMemoryScenarioLibrary(listOf(scenarioWith("S01", ReviewStatus.DRAFT)), listOf(error), usedBuiltIn = true)
        val s = AboutViewModel({ lib }, showDebug = true).state.value
        s.showDebug.shouldBeTrue()
        s.usedBuiltIn.shouldBeTrue()
        s.loadErrors shouldHaveSize 1
        s.loadErrors.single() shouldContain "S09.json"
        s.loadErrors.single() shouldContain "signs"
    }

    // **Validates: Requirements 22.3**
    test("for any library, draft + reviewed equals the number of scenarios") {
        checkAll(50, Arb.library()) { scenarios ->
            val lib = InMemoryScenarioLibrary(scenarios)
            val s = AboutViewModel({ lib }).state.value
            s.reviewedCount shouldBe lib.scenarios.count { it.reviewStatus == ReviewStatus.REVIEWED }
            s.draftCount shouldBe lib.scenarios.count { it.reviewStatus == ReviewStatus.DRAFT }
            s.totalCount shouldBe lib.scenarios.size
        }
    }
})
