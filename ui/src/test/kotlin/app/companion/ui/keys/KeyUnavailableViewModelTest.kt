package app.companion.ui.keys

import app.companion.ui.settings.DataEraser
import app.companion.ui.settings.SessionStopper
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** Считает вызовы удаления; при [succeed] = false удаление не выполняется. */
private class CountingEraser(var succeed: Boolean = true) : DataEraser {
    var allDataCalls = 0
    var recordsCalls = 0

    override suspend fun deleteAllRecords(): Boolean {
        recordsCalls++
        return succeed
    }

    override suspend fun deleteAllData(): Boolean {
        allDataCalls++
        return succeed
    }
}

private class CountingStopper : SessionStopper {
    var calls = 0
    override fun stop() {
        calls++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class KeyUnavailableViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    fun viewModel(readable: Boolean, eraser: DataEraser = CountingEraser(), stopper: SessionStopper = CountingStopper()) =
        KeyUnavailableViewModel(RecordsReadability { readable }, eraser, stopper)

    test("key unavailable: the message is shown and nothing is deleted before confirmation (15.11)") {
        val eraser = CountingEraser()
        val vm = viewModel(readable = false, eraser = eraser)

        vm.state.value.checking.shouldBeFalse()
        vm.state.value.unreadable.shouldBeTrue()
        vm.state.value.confirmDeleteAll.shouldBeFalse()
        eraser.allDataCalls shouldBe 0
        eraser.recordsCalls shouldBe 0
    }

    test("readable records or no records: the message is not shown") {
        val vm = viewModel(readable = true)
        vm.state.value.checking.shouldBeFalse()
        vm.state.value.unreadable.shouldBeFalse()
        vm.onRequestDeleteAll()
        vm.state.value.confirmDeleteAll.shouldBeFalse()
    }

    test("a failing check is not treated as an unavailable key") {
        val vm = KeyUnavailableViewModel(RecordsReadability { error("db") }, CountingEraser(), CountingStopper())
        vm.state.value.unreadable.shouldBeFalse()
    }

    test("confirm: all data is erased once, the session is stopped and first launch follows (15.6)") {
        val eraser = CountingEraser()
        val stopper = CountingStopper()
        val vm = viewModel(readable = false, eraser = eraser, stopper = stopper)
        var deleted = 0

        vm.onRequestDeleteAll()
        vm.state.value.confirmDeleteAll.shouldBeTrue()
        vm.onConfirmDeleteAll { deleted++ }
        // Повторное подтверждение без нового диалога ничего не делает.
        vm.onConfirmDeleteAll { deleted++ }

        eraser.allDataCalls shouldBe 1
        eraser.recordsCalls shouldBe 0
        stopper.calls shouldBe 1
        deleted shouldBe 1
        vm.state.value.erasing.shouldBeFalse()
        vm.state.value.deleteFailed.shouldBeFalse()
    }

    test("cancel: nothing is deleted and the message stays (15.11)") {
        val eraser = CountingEraser()
        val vm = viewModel(readable = false, eraser = eraser)
        var deleted = false

        vm.onRequestDeleteAll()
        vm.onCancelDeleteAll()
        vm.onConfirmDeleteAll { deleted = true }

        eraser.allDataCalls shouldBe 0
        deleted.shouldBeFalse()
        vm.state.value.confirmDeleteAll.shouldBeFalse()
        vm.state.value.unreadable.shouldBeTrue()
    }

    test("a failed erase shows a message, stays on the screen and can be retried") {
        val eraser = CountingEraser(succeed = false)
        val vm = viewModel(readable = false, eraser = eraser)
        var deleted = false

        vm.onRequestDeleteAll()
        vm.onConfirmDeleteAll { deleted = true }
        deleted.shouldBeFalse()
        vm.state.value.deleteFailed.shouldBeTrue()

        eraser.succeed = true
        vm.onDismissFailure()
        vm.onRequestDeleteAll()
        vm.onConfirmDeleteAll { deleted = true }
        deleted.shouldBeTrue()
        eraser.allDataCalls shouldBe 2
    }
})
