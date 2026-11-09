package app.companion.core.record

import app.companion.core.FakeClock
import app.companion.core.InMemorySessionStore
import app.companion.core.filter.TextType
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant

class SessionRecorderTest : StringSpec({

    val zone = "Europe/Kyiv"
    val start = Instant.parse("2024-01-01T09:00:00Z")
    fun ts(s: Long) = Timestamp(start.epochSecond + s, zone)

    fun recorder(store: InMemorySessionStore, clock: FakeClock, delays: MutableList<Long>, ids: Iterator<String>) =
        SessionRecorder(store, clock, sleeper = { delays += it }, newId = { RecordId(ids.next()) })

    "upsert twice with the same id keeps one record" {
        val store = InMemorySessionStore()
        val record = RecordAssembler.close(
            RecordAssembler.build(OpenRecordHeader(RecordId("a"), RecordKind.ACTIVE_SESSION, ts(0)), emptyList()),
            ts(10), CloseReason.USER_STOP,
        )
        store.upsert(record) shouldBe SaveResult.Saved
        store.upsert(record.let { it as ActiveSessionRecord }.copy(positiveCount = 1)) shouldBe SaveResult.Saved
        store.list() shouldHaveSize 1
        (store.get(RecordId("a")) as ActiveSessionRecord).positiveCount shouldBe 1
    }

    "recorder builds the record from events and saves it once" {
        val store = InMemorySessionStore()
        val clock = FakeClock(start)
        val delays = mutableListOf<Long>()
        val rec = recorder(store, clock, delays, listOf("r1").iterator())
        rec.open(RecordKind.ACTIVE_SESSION)
        rec.append(RecordEvent.PauseStarted(ts(10)))
        rec.append(RecordEvent.PauseEnded(ts(20), PauseExit.RESUME_PRESSED))
        rec.append(RecordEvent.Replacement(ReplacementEvent(ts(30), TextType.PROMPT, "LEGAL_GUARANTEE")))
        rec.append(RecordEvent.Positive(ts(40)))
        rec.append(RecordEvent.PauseStarted(ts(50)))
        clock.advanceSeconds(100)

        rec.close(CloseReason.USER_STOP) shouldBe SaveResult.Saved

        val saved = store.get(RecordId("r1")).shouldBeInstanceOf<ActiveSessionRecord>()
        saved.endedAt shouldBe ts(100)
        saved.closeReason shouldBe CloseReason.USER_STOP
        saved.positiveCount shouldBe 1
        saved.replacements shouldHaveSize 1
        saved.pauses shouldContainExactly listOf(
            PausePeriod(ts(10), ts(20), PauseExit.RESUME_PRESSED),
            PausePeriod(ts(50), ts(100), PauseExit.STOPPED),
        )
        store.list() shouldHaveSize 1
        store.openJournals().isEmpty() shouldBe true
        store.upsertAttempts shouldBe 1
        delays.isEmpty() shouldBe true
    }

    "save succeeds on the 3rd attempt with 1 s between attempts" {
        val store = InMemorySessionStore()
        val delays = mutableListOf<Long>()
        val rec = recorder(store, FakeClock(start), delays, listOf("r2").iterator())
        rec.open(RecordKind.EVENING)
        store.failNext(2, StorageFailure.NO_SPACE)

        rec.close(CloseReason.DIALOGUE_COMPLETED) shouldBe SaveResult.Saved

        store.upsertAttempts shouldBe 3
        delays shouldContainExactly listOf(1_000L, 1_000L)
        store.list() shouldHaveSize 1
        rec.pending.shouldBeNull()
    }

    "all attempts fail: typed failure, no partial record, earlier records intact" {
        val store = InMemorySessionStore()
        val delays = mutableListOf<Long>()
        val rec = recorder(store, FakeClock(start), delays, listOf("old", "new").iterator())
        rec.open(RecordKind.ACTIVE_SESSION)
        rec.close(CloseReason.USER_STOP) shouldBe SaveResult.Saved
        val before = store.snapshot()

        rec.open(RecordKind.ACTIVE_SESSION)
        rec.append(RecordEvent.Positive(ts(5)))
        store.failAlways = StorageFailure.NO_SPACE
        rec.close(CloseReason.USER_STOP) shouldBe SaveResult.Failed(StorageFailure.NO_SPACE)

        store.upsertAttempts shouldBe 1 + 4
        delays shouldContainExactly listOf(1_000L, 1_000L, 1_000L)
        store.snapshot() shouldBe before
        store.get(RecordId("new")).shouldBeNull()
        rec.pending.shouldNotBeNull().positiveCount shouldBe 1

        store.failAlways = null
        rec.retrySave() shouldBe SaveResult.Saved
        store.list() shouldHaveSize 2
        rec.pending.shouldBeNull()
    }

    "invalid record is not saved and stays pending" {
        val store = InMemorySessionStore()
        val rec = recorder(store, FakeClock(start), mutableListOf(), listOf("e1").iterator())
        rec.open(RecordKind.EVENING)
        rec.append(RecordEvent.Remark(ts(1)))

        val result = rec.close(CloseReason.DIALOGUE_COMPLETED)

        result shouldBe SaveResult.Invalid(listOf(RecordInvariants.POSITIVE_RATIO))
        store.upsertAttempts shouldBe 0
        rec.pending.shouldNotBeNull()
    }

    "crash recovery closes open records with end = last event time" {
        val store = InMemorySessionStore()
        val clock = FakeClock(start)
        val rec = recorder(store, clock, mutableListOf(), listOf("c1").iterator())
        rec.open(RecordKind.ACTIVE_SESSION)
        rec.append(RecordEvent.Positive(ts(15)))
        rec.append(RecordEvent.PauseStarted(ts(30)))
        rec.append(RecordEvent.Replacement(ReplacementEvent(ts(42), TextType.PROMPT, "LEGAL_GUARANTEE")))
        // Процесс «упал»: close() не вызван. Новый запуск:
        store.list() shouldHaveSize 0

        store.closeOpenRecordsAfterCrash(start.plusSeconds(3_600)) shouldContainExactly listOf(RecordId("c1"))

        val restored = store.get(RecordId("c1")).shouldBeInstanceOf<ActiveSessionRecord>()
        restored.startedAt shouldBe ts(0)
        restored.endedAt shouldBe ts(42)
        restored.closeReason shouldBe CloseReason.CRASH_RECOVERED
        restored.positiveCount shouldBe 1
        restored.pauses shouldContainExactly listOf(PausePeriod(ts(30), ts(42), PauseExit.STOPPED))
        RecordInvariants.violations(restored) shouldBe emptyList()
        store.openJournals().isEmpty() shouldBe true
        store.closeOpenRecordsAfterCrash(start.plusSeconds(3_700)) shouldBe emptyList()
    }

    "crash recovery of an evening without events ends at start" {
        val store = InMemorySessionStore()
        val rec = recorder(store, FakeClock(start), mutableListOf(), listOf("c2").iterator())
        rec.open(RecordKind.EVENING)

        store.closeOpenRecordsAfterCrash(start.plusSeconds(60))

        val restored = store.get(RecordId("c2")).shouldBeInstanceOf<EveningRecord>()
        restored.endedAt shouldBe ts(0)
        restored.closeReason shouldBe CloseReason.CRASH_RECOVERED
    }

    "journal failure does not break the session" {
        val store = InMemorySessionStore().apply { failJournal = true }
        val rec = recorder(store, FakeClock(start), mutableListOf(), listOf("j1").iterator())
        rec.open(RecordKind.ACTIVE_SESSION)
        rec.append(RecordEvent.Positive(ts(3)))
        rec.close(CloseReason.USER_STOP) shouldBe SaveResult.Saved
        (store.get(RecordId("j1")) as ActiveSessionRecord).positiveCount shouldBe 1
    }
})
