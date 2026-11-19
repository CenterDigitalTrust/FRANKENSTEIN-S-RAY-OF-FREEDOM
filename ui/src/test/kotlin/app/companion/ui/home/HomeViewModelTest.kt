package app.companion.ui.home

import app.companion.core.escalation.ContactRole
import app.companion.core.record.CloseReason
import app.companion.core.record.DayRating
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecommendationRecord
import app.companion.core.record.RecordId
import app.companion.core.record.TextSourceEvening
import app.companion.core.record.TomorrowPlanRecord
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    val zone = ZoneId.of("Europe/Kyiv")

    class FakeClock(var instant: Instant, private val zone: ZoneId) : Clock {
        override fun now(): Instant = instant
        override fun zone(): ZoneId = zone
    }

    fun at(day: Int, hour: Int, minute: Int = 0): Instant =
        ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, zone).toInstant()

    fun rec(id: String, notSuitable: Boolean = false, done: Boolean = false) = RecommendationRecord(
        id = id,
        text = "Text $id",
        notSuitableAt = if (notSuitable) Timestamp.of(at(30, 21), zone) else null,
        doneAt = if (done) Timestamp.of(at(31, 9), zone) else null,
    )

    fun evening(recommendations: List<RecommendationRecord>) = EveningRecord(
        id = RecordId("evening-1"),
        startedAt = Timestamp.of(at(30, 20), zone),
        endedAt = Timestamp.of(at(30, 20, 30), zone),
        closeReason = CloseReason.DIALOGUE_COMPLETED,
        rating = DayRating.Value(4),
        turns = emptyList(),
        situations = emptyList(),
        positiveCount = 0,
        remarkCount = 0,
        replacements = emptyList(),
        escalations = emptyList(),
        plan = TomorrowPlanRecord(recommendations, ContactRole.TRUSTED_PERSON, listOf("Avoid A"), TextSourceEvening.BASE_MODE),
        summary = null,
    )

    class RecordingMarks(var fail: Boolean = false) : RecommendationMarkSink {
        val marks = mutableListOf<Pair<String, RecommendationMark>>()
        override suspend fun mark(eveningId: RecordId, recommendationId: String, mark: RecommendationMark, at: Timestamp) {
            if (fail) error("store unavailable")
            marks += recommendationId to mark
        }
    }

    class Fixture(
        lastEvening: EveningRecord?,
        now: Instant,
        zone: ZoneId,
        val marks: RecordingMarks = RecordingMarks(),
    ) {
        val clock = FakeClock(now, zone)
        val status = MutableStateFlow(SessionStatus.IDLE)
        val input = MutableStateFlow(HomePlanInput(lastEvening))
        val baseMode = MutableStateFlow(false)
        val interrupted = MutableStateFlow(false)
        var interruptedSeen = 0
        val vm = HomeViewModel(status, input, baseMode, interrupted, marks, clock, onInterruptedSeen = { interruptedSeen++ })
    }

    test("plan of yesterday's evening is visible the next day without not-suitable items (13.5)") {
        val f = Fixture(evening(listOf(rec("a"), rec("b", notSuitable = true), rec("c", done = true))), at(31, 8), zone)
        val plan = f.vm.state.value.plan.shouldNotBeNull()
        plan.recommendations.map { it.id } shouldContainExactly listOf("a", "c")
        plan.recommendations.map { it.done } shouldContainExactly listOf(false, true)
        plan.callRole shouldBe ContactRole.TRUSTED_PERSON
        plan.avoid shouldContainExactly listOf("Avoid A")
        plan.noRecommendations shouldBe false
    }

    test("plan is hidden on the evening day, after that day and after the next evening (13.5)") {
        val f = Fixture(evening(listOf(rec("a"))), at(30, 22), zone)
        f.vm.state.value.plan.shouldBeNull()
        f.clock.instant = at(31, 0, 1)
        f.vm.refresh()
        f.vm.state.value.plan.shouldNotBeNull()
        f.input.value = f.input.value.copy(nextEveningFinished = true)
        f.vm.state.value.plan.shouldBeNull()
        f.input.value = f.input.value.copy(nextEveningFinished = false)
        f.clock.instant = at(31, 23, 59)
        f.vm.refresh()
        f.vm.state.value.plan.shouldNotBeNull()
        f.clock.instant = at(31, 23, 59).plusSeconds(60)
        f.vm.refresh()
        f.vm.state.value.plan.shouldBeNull()
    }

    test("no evening: no plan") {
        Fixture(null, at(31, 8), zone).vm.state.value.plan.shouldBeNull()
    }

    test("all recommendations excluded: no-recommendations state with contact and avoid items (13.9)") {
        val f = Fixture(evening(emptyList()), at(31, 8), zone)
        val plan = f.vm.state.value.plan.shouldNotBeNull()
        plan.noRecommendations shouldBe true
        plan.callRole shouldBe ContactRole.TRUSTED_PERSON
    }

    test("not suitable removes the item at once and saves the mark (13.6)") {
        val f = Fixture(evening(listOf(rec("a"), rec("b"))), at(31, 8), zone)
        f.vm.onNotSuitable("a")
        f.vm.state.value.plan!!.recommendations.map { it.id } shouldContainExactly listOf("b")
        f.marks.marks shouldContainExactly listOf("a" to RecommendationMark.NOT_SUITABLE)
    }

    test("done marks the item once and keeps it on screen (13.7)") {
        val f = Fixture(evening(listOf(rec("a"))), at(31, 8), zone)
        f.vm.onDone("a")
        f.vm.onDone("a")
        f.vm.state.value.plan!!.recommendations.single().done shouldBe true
        f.marks.marks shouldContainExactly listOf("a" to RecommendationMark.DONE)
    }

    test("failed save restores the item and shows an error") {
        val f = Fixture(evening(listOf(rec("a"))), at(31, 8), zone, RecordingMarks(fail = true))
        f.vm.onNotSuitable("a")
        f.vm.state.value.plan!!.recommendations.map { it.id } shouldContainExactly listOf("a")
        f.vm.state.value.markFailed shouldBe true
        f.vm.onDismissMarkError()
        f.vm.state.value.markFailed shouldBe false
    }

    test("marks for unknown ids are ignored") {
        val f = Fixture(evening(listOf(rec("a"))), at(31, 8), zone)
        f.vm.onNotSuitable("zzz")
        f.vm.onDone("zzz")
        f.marks.marks shouldBe emptyList()
    }

    test("hiding is visible while the save is still running") {
        val gate = CompletableDeferred<Unit>()
        val f = Fixture(evening(listOf(rec("a"))), at(31, 8), zone)
        val vm = HomeViewModel(
            f.status, f.input, f.baseMode, f.interrupted,
            marks = { _, _, _, _ -> gate.await() },
            clock = f.clock,
        )
        vm.onNotSuitable("a")
        vm.state.value.plan!!.noRecommendations shouldBe true
        gate.complete(Unit)
        vm.state.value.markFailed shouldBe false
    }

    test("start is enabled only while idle; status, base mode and interrupted notice follow inputs (3.1, 5.5)") {
        val f = Fixture(null, at(31, 8), zone)
        f.vm.state.value.startEnabled shouldBe true
        f.status.value = SessionStatus.RUNNING
        f.vm.state.value.startEnabled shouldBe false
        f.status.value = SessionStatus.PAUSED
        f.vm.state.value.status shouldBe SessionStatus.PAUSED
        f.vm.state.value.startEnabled shouldBe false
        f.baseMode.value = true
        f.vm.state.value.baseMode shouldBe true
        f.interrupted.value = true
        f.vm.state.value.interrupted shouldBe true
        f.vm.onDismissInterrupted()
        f.vm.state.value.interrupted shouldBe false
        f.interruptedSeen shouldBe 1
    }
})
