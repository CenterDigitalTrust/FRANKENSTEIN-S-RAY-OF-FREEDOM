package app.companion.ui.consent

import app.companion.core.model.Language
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ConsentViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    class RecordingSink(private val result: Boolean = true) : ConsentSink {
        val decisions = mutableListOf<ConsentDecision>()
        override suspend fun confirm(decision: ConsentDecision): Boolean {
            decisions += decision
            return result
        }
    }

    fun viewModel(sink: ConsentSink) = ConsentViewModel(Language.UK, ConsentText.VERSION, sink)

    test("checkbox is unchecked, toggles are off and confirm is disabled on show (1.2, 1.3, 1.11)") {
        val state = viewModel(RecordingSink()).state.value
        state.checked shouldBe false
        state.openAi shouldBe false
        state.curatorNotify shouldBe false
        state.confirmEnabled shouldBe false
    }

    test("confirm with unchecked box records nothing (1.3)") {
        val sink = RecordingSink()
        var confirmed = false
        val vm = viewModel(sink)
        vm.onOpenAiChange(true)
        vm.onConfirm { confirmed = true }
        sink.decisions.shouldBeEmpty()
        confirmed shouldBe false
    }

    test("confirm is enabled only while the box is checked; toggles do not affect it (1.3, 1.11)") {
        val vm = viewModel(RecordingSink())
        vm.onCuratorNotifyChange(true)
        vm.state.value.confirmEnabled shouldBe false
        vm.onCheckedChange(true)
        vm.state.value.confirmEnabled shouldBe true
        vm.onOpenAiChange(true)
        vm.onCuratorNotifyChange(false)
        vm.state.value.confirmEnabled shouldBe true
        vm.onCheckedChange(false)
        vm.state.value.confirmEnabled shouldBe false
    }

    test("confirm passes version, language and toggles to the sink, then calls back (1.5)") {
        val sink = RecordingSink()
        var confirmed = false
        val vm = viewModel(sink)
        vm.onOpenAiChange(true)
        vm.onCheckedChange(true)
        vm.onConfirm { confirmed = true }
        sink.decisions shouldContainExactly listOf(
            ConsentDecision(ConsentText.VERSION, Language.UK, openAi = true, curatorNotify = false),
        )
        confirmed shouldBe true
    }

    test("confirm is disabled while saving") {
        val gate = CompletableDeferred<Boolean>()
        val vm = viewModel { gate.await() }
        vm.onCheckedChange(true)
        vm.onConfirm {}
        vm.state.value.confirmEnabled shouldBe false
        gate.complete(true)
        vm.state.value.saving shouldBe false
    }

    test("failed save shows the error, unchecks the box and does not call back (1.6)") {
        var confirmed = false
        val vm = viewModel(RecordingSink(result = false))
        vm.onCheckedChange(true)
        vm.onConfirm { confirmed = true }
        val state = vm.state.value
        state.saveFailed shouldBe true
        state.checked shouldBe false
        state.confirmEnabled shouldBe false
        confirmed shouldBe false
    }

    test("a throwing sink is treated as a failed save (1.6)") {
        val vm = viewModel { error("disk full") }
        vm.onCheckedChange(true)
        vm.onConfirm {}
        vm.state.value.saveFailed shouldBe true
    }
})
