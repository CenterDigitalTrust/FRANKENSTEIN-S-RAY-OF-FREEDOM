package app.companion.core.record

import kotlinx.serialization.json.Json

/** JSON UTF-8 представление Записи_сессии для шифрования и хранения (14.6). */
object RecordCodec {
    private val json = Json {
        encodeDefaults = true
        classDiscriminator = "kind"
    }

    fun encode(record: SessionRecord): ByteArray =
        json.encodeToString(SessionRecord.serializer(), record).toByteArray(Charsets.UTF_8)

    fun decode(bytes: ByteArray): SessionRecord =
        json.decodeFromString(SessionRecord.serializer(), bytes.toString(Charsets.UTF_8))

    fun encodeEvent(event: RecordEvent): ByteArray =
        json.encodeToString(RecordEvent.serializer(), event).toByteArray(Charsets.UTF_8)

    fun decodeEvent(bytes: ByteArray): RecordEvent =
        json.decodeFromString(RecordEvent.serializer(), bytes.toString(Charsets.UTF_8))
}
