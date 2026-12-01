package app.companion.screens

import app.companion.core.InMemorySessionStore
import app.companion.core.crypto.RecordCipherException
import app.companion.core.record.RecordHeader
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SessionRecord
import app.companion.core.record.SessionStore
import app.companion.core.time.Timestamp
import app.companion.data.crypto.KeyUnavailableException
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

private fun header(id: String, startedAt: Long) =
    RecordHeader(RecordId(id), RecordKind.ACTIVE_SESSION, Timestamp(startedAt, "Europe/Kyiv"), Timestamp(startedAt + 60, "Europe/Kyiv"), null)

/** Заголовки по убыванию времени начала, как `EncryptedSessionStore.list`; [read] решает, что вернёт `get`. */
private class ProbeStore(
    private val headers: List<RecordHeader>,
    private val read: (RecordId) -> SessionRecord?,
    private val delegate: SessionStore = InMemorySessionStore(),
) : SessionStore by delegate {
    val reads = mutableListOf<RecordId>()
    var deletes = 0

    override suspend fun list(): List<RecordHeader> = headers
    override suspend fun get(id: RecordId): SessionRecord? {
        reads += id
        return read(id)
    }
    override suspend fun delete(id: RecordId) {
        deletes++
    }
    override suspend fun deleteAll() {
        deletes++
    }
}

class RecordsKeyProbeTest : FunSpec({
    val headers = listOf(header("new", 2_000), header("old", 1_000))

    test("no records yet: records are readable and nothing is decrypted") {
        val store = ProbeStore(emptyList(), read = { error("must not read") })
        RecordsKeyProbe(store).readable().shouldBeTrue()
        store.reads.size shouldBe 0
    }

    test("an unavailable key makes records unreadable, and nothing is deleted (15.11)") {
        val store = ProbeStore(headers, read = { throw KeyUnavailableException("records key missing") })
        RecordsKeyProbe(store).readable().shouldBeFalse()
        store.deletes shouldBe 0
    }

    test("the oldest record is probed; a record the key cannot decrypt makes records unreadable") {
        val store = ProbeStore(headers, read = { id -> if (id.value == "old") throw RecordCipherException("bad tag") else null })
        RecordsKeyProbe(store).readable().shouldBeFalse()
        store.reads shouldContainExactly listOf(RecordId("old"))
    }

    test("a decrypted record or an error unrelated to the key keeps records readable") {
        RecordsKeyProbe(ProbeStore(headers, read = { null })).readable().shouldBeTrue()
        RecordsKeyProbe(ProbeStore(headers, read = { throw IllegalArgumentException("format") })).readable().shouldBeTrue()
        val listFails = object : SessionStore by InMemorySessionStore() {
            override suspend fun list(): List<RecordHeader> = error("db")
        }
        RecordsKeyProbe(listFails).readable().shouldBeTrue()
    }
})

