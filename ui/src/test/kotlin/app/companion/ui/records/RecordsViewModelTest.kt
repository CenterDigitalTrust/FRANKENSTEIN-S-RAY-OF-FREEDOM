package app.companion.ui.records

import app.companion.core.InMemorySessionStore
import app.companion.core.record.CloseReason
import app.companion.core.record.RecordId
import app.companion.core.record.SessionRecord
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class RecordsViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    class Fixture(vararg records: SessionRecord) {
        val memory = InMemorySessionStore()
        val store = UnreadableStore(memory)
        val exported = mutableListOf<List<RecordId>>()
        var exportResult = true
        val vm = RecordsViewModel(store) { list ->
            exported += list.map { it.id }
            exportResult
        }

        init {
            runBlocking { records.forEach { memory.upsert(it) } }
        }
    }

    val a = activeRecord("a", start = 1_000, end = 1_030)
    val b = activeRecord("b", start = 5_000, end = 5_000 + 3 * 3_600 + 120, reason = CloseReason.CRASH_RECOVERED)
    val c = eveningRecord("c", start = 3_000, summary = null)

    test("no records: the 'no records' message and no export") {
        val f = Fixture()
        f.vm.state.value.loading.shouldBeTrue()
        f.vm.refresh()
        val s = f.vm.state.value
        s.loading.shouldBeFalse()
        s.items.shouldBeEmpty()
        s.empty.shouldBeTrue()
        s.canExport.shouldBeFalse()
    }

    test("list is sorted from newest to oldest with duration and the interrupted mark") {
        val f = Fixture(a, b, c)
        f.vm.refresh()
        val items = f.vm.state.value.items
        items.map { it.id.value } shouldContainExactly listOf("b", "c", "a")
        items[0].durationSeconds shouldBe 3 * 3_600L + 120
        items[0].interrupted.shouldBeTrue()
        items[2].durationSeconds shouldBe 30L
        items[2].interrupted.shouldBeFalse()
        f.vm.state.value.empty.shouldBeFalse()
    }

    test("record without end time has unknown duration") {
        val f = Fixture(activeRecord("open", start = 10, end = null, reason = null))
        f.vm.refresh()
        f.vm.state.value.items.single().durationSeconds.shouldBeNull()
    }

    test("cancel in the delete dialog leaves the record unchanged") {
        val f = Fixture(a, c)
        f.vm.refresh()
        f.vm.onRequestDelete(a.id)
        f.vm.state.value.confirmDelete shouldBe a.id
        f.vm.onCancelDelete()
        f.vm.state.value.confirmDelete.shouldBeNull()
        f.memory.get(a.id) shouldBe a
        f.vm.state.value.items.map { it.id } shouldContainExactly listOf(c.id, a.id)
    }

    test("confirmed delete removes the record from the store, the list and the selection") {
        val f = Fixture(a, c)
        f.vm.refresh()
        f.vm.onToggleSelected(a.id)
        f.vm.onRequestDelete(a.id)
        f.vm.onConfirmDelete()
        f.memory.get(a.id).shouldBeNull()
        val s = f.vm.state.value
        s.items.map { it.id } shouldContainExactly listOf(c.id)
        s.selected.shouldBeEmpty()
        s.confirmDelete.shouldBeNull()
    }

    test("delete without the dialog does nothing") {
        val f = Fixture(a)
        f.vm.refresh()
        f.vm.onConfirmDelete()
        f.memory.get(a.id) shouldBe a
    }

    test("failed delete shows a notice and keeps the record") {
        val f = Fixture(a)
        f.vm.refresh()
        f.store.failDelete = true
        f.vm.onRequestDelete(a.id)
        f.vm.onConfirmDelete()
        f.vm.state.value.notices shouldContainExactly listOf(RecordsNotice.DELETE_FAILED)
        f.vm.state.value.items.map { it.id } shouldContainExactly listOf(a.id)
        f.memory.get(a.id) shouldBe a
    }

    test("export is unavailable without a selection") {
        val f = Fixture(a, b)
        f.vm.refresh()
        f.vm.onExport()
        f.exported.shouldBeEmpty()
    }

    test("export passes only the selected records in list order") {
        val f = Fixture(a, b, c)
        f.vm.refresh()
        f.vm.onToggleSelected(a.id)
        f.vm.onToggleSelected(b.id)
        f.vm.onToggleSelected(c.id)
        f.vm.onToggleSelected(c.id) // снята отметка
        f.vm.state.value.canExport.shouldBeTrue()
        f.vm.onExport()
        f.exported shouldContainExactly listOf(listOf(b.id, a.id))
        f.vm.state.value.exporting.shouldBeFalse()
        f.vm.state.value.notices.shouldBeEmpty()
    }

    test("a record deleted elsewhere drops out of the selection and the export") {
        val f = Fixture(a, b)
        f.vm.refresh()
        f.vm.onToggleSelected(a.id)
        f.vm.onToggleSelected(b.id)
        f.memory.delete(a.id)
        f.vm.onExport()
        f.exported shouldContainExactly listOf(listOf(b.id))
        f.vm.refresh()
        f.vm.state.value.selected shouldBe setOf(b.id)
    }

    test("failed export shows a notice") {
        val f = Fixture(a)
        f.exportResult = false
        f.vm.refresh()
        f.vm.onToggleSelected(a.id)
        f.vm.onExport()
        f.vm.state.value.notices shouldContainExactly listOf(RecordsNotice.EXPORT_FAILED)
        f.vm.onDismissNotice(RecordsNotice.EXPORT_FAILED)
        f.vm.state.value.notices.shouldBeEmpty()
    }

    test("unknown ids cannot be selected or deleted") {
        val f = Fixture(a)
        f.vm.refresh()
        f.vm.onToggleSelected(RecordId("missing"))
        f.vm.onRequestDelete(RecordId("missing"))
        f.vm.state.value.selected.shouldBeEmpty()
        f.vm.state.value.confirmDelete.shouldBeNull()
    }

    test("unreadable list shows a notice instead of the 'no records' message; retry recovers") {
        val f = Fixture(a)
        f.store.failList = true
        f.vm.refresh()
        f.vm.state.value.notices shouldContainExactly listOf(RecordsNotice.LOAD_FAILED)
        f.vm.state.value.empty.shouldBeFalse()
        f.store.failList = false
        f.vm.refresh()
        f.vm.state.value.notices.shouldBeEmpty()
        f.vm.state.value.items.singleOrNull().shouldNotBeNull().id shouldBe a.id
    }
})
