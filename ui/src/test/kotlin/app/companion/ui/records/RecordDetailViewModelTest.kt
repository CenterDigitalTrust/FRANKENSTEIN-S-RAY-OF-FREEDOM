package app.companion.ui.records

import app.companion.core.InMemorySessionStore
import app.companion.core.SoftwareEcSigner
import app.companion.core.record.DaySummaryRecord
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordId
import app.companion.core.record.SessionRecord
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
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
class RecordDetailViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    val signer = SoftwareEcSigner()

    class Fixture(record: SessionRecord?, id: RecordId = record?.id ?: RecordId("missing"), key: () -> ByteArray) {
        val memory = InMemorySessionStore()
        val store = UnreadableStore(memory)

        init {
            runBlocking { record?.let { memory.upsert(it) } }
        }

        val vm = RecordDetailViewModel(id, store, key)
    }

    suspend fun signedEvening(id: String): EveningRecord {
        val signature = signer.sign(sampleSummary).getOrThrow()
        return eveningRecord(id, start = 2_000, summary = DaySummaryRecord(sampleSummary, signature, unsigned = false))
    }

    test("signed summary that was not changed: integrity confirmed") {
        val f = Fixture(signedEvening("e1"), key = signer::publicKeyX509)
        val s = f.vm.state.value
        s.loading.shouldBeFalse()
        s.integrity shouldBe IntegrityStatus.CONFIRMED
        s.item.shouldNotBeNull().durationSeconds shouldBe 600L
    }

    test("changed summary field: integrity broken") {
        val original = signedEvening("e2")
        val summary = original.summary.shouldNotBeNull()
        val changed = original.copy(
            summary = summary.copy(summary = summary.summary.copy(wentWell = listOf("Something else"))),
        )
        Fixture(changed, key = signer::publicKeyX509).vm.state.value.integrity shouldBe IntegrityStatus.BROKEN
    }

    test("signature checked with a different key: integrity broken") {
        val other = SoftwareEcSigner()
        Fixture(signedEvening("e3"), key = other::publicKeyX509).vm.state.value.integrity shouldBe IntegrityStatus.BROKEN
    }

    test("public key not available: integrity cannot be confirmed") {
        Fixture(signedEvening("e4"), key = { throw IllegalStateException("no key") })
            .vm.state.value.integrity shouldBe IntegrityStatus.BROKEN
    }

    test("summary saved without signature") {
        val record = eveningRecord("e5", start = 2_000, summary = DaySummaryRecord(sampleSummary, null, unsigned = true))
        Fixture(record, key = signer::publicKeyX509).vm.state.value.integrity shouldBe IntegrityStatus.UNSIGNED
    }

    test("evening record without summary and active session: no integrity line") {
        Fixture(eveningRecord("e6", 2_000, null), key = signer::publicKeyX509).vm.state.value.integrity.shouldBeNull()
        val active = Fixture(activeRecord("s1", 100, 400), key = signer::publicKeyX509).vm.state.value
        active.integrity.shouldBeNull()
        active.record shouldBe activeRecord("s1", 100, 400)
        active.item.shouldNotBeNull().durationSeconds shouldBe 300L
    }

    test("missing record: not found") {
        val s = Fixture(null, key = signer::publicKeyX509).vm.state.value
        s.notFound.shouldBeTrue()
        s.record.shouldBeNull()
    }

    test("unreadable record: load failed, retry recovers") {
        val record = activeRecord("s2", 100, 200)
        val memory = InMemorySessionStore()
        runBlocking { memory.upsert(record) }
        val store = UnreadableStore(memory).apply { failGet = true }
        val vm = RecordDetailViewModel(record.id, store, signer::publicKeyX509)
        vm.state.value.loadFailed.shouldBeTrue()
        store.failGet = false
        vm.onRetry()
        vm.state.value.loadFailed.shouldBeFalse()
        vm.state.value.record shouldBe record
    }

    test("delete: cancel keeps the record, confirm removes it") {
        val record = activeRecord("s3", 100, 200)
        val f = Fixture(record, key = signer::publicKeyX509)
        f.vm.onRequestDelete()
        f.vm.state.value.confirmDelete.shouldBeTrue()
        f.vm.onCancelDelete()
        f.vm.state.value.confirmDelete.shouldBeFalse()
        f.memory.get(record.id) shouldBe record

        f.vm.onRequestDelete()
        f.vm.onConfirmDelete()
        f.vm.state.value.deleted.shouldBeTrue()
        f.vm.state.value.record.shouldBeNull()
        f.memory.get(record.id).shouldBeNull()
    }

    test("failed delete keeps the record and shows a message") {
        val record = activeRecord("s4", 100, 200)
        val f = Fixture(record, key = signer::publicKeyX509)
        f.store.failDelete = true
        f.vm.onRequestDelete()
        f.vm.onConfirmDelete()
        f.vm.state.value.deleteFailed.shouldBeTrue()
        f.vm.state.value.deleted.shouldBeFalse()
        f.memory.get(record.id) shouldBe record
    }
})
