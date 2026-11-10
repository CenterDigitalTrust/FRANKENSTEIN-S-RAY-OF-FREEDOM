package app.companion.core.signing

import java.math.BigDecimal
import java.text.Normalizer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Каноническая сериализация JSON для подписи (21.2): ключи по алфавиту (по UTF-16), без пробелов,
 * строки и ключи в NFC, числа без экспоненты и без лишних нулей, результат в UTF-8.
 * Одинаковые по содержанию элементы дают одинаковые байты независимо от порядка ключей.
 */
object CanonicalJson {
    fun encode(element: JsonElement): ByteArray = encodeToString(element).toByteArray(Charsets.UTF_8)

    fun encodeToString(element: JsonElement): String = StringBuilder().also { write(element, it) }.toString()

    private fun write(element: JsonElement, out: StringBuilder) {
        when (element) {
            is JsonObject -> {
                val entries = element.entries.map { (k, v) -> nfc(k) to v }.sortedBy { it.first }
                require(entries.map { it.first }.toSet().size == entries.size) { "duplicate keys after NFC" }
                out.append('{')
                entries.forEachIndexed { i, (k, v) ->
                    if (i > 0) out.append(',')
                    writeString(k, out)
                    out.append(':')
                    write(v, out)
                }
                out.append('}')
            }
            is JsonArray -> {
                out.append('[')
                element.forEachIndexed { i, v ->
                    if (i > 0) out.append(',')
                    write(v, out)
                }
                out.append(']')
            }
            JsonNull -> out.append("null")
            is JsonPrimitive -> when {
                element.isString -> writeString(nfc(element.content), out)
                element.content == "true" || element.content == "false" -> out.append(element.content)
                else -> out.append(number(element.content))
            }
        }
    }

    private fun number(content: String): String {
        val value = BigDecimal(content).stripTrailingZeros()
        return if (value.signum() == 0) "0" else value.toPlainString()
    }

    private fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

    private fun writeString(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\b' -> out.append("\\b")
            '\u000C' -> out.append("\\f")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c < ' ') out.append("\\u%04x".format(c.code)) else out.append(c)
        }
        out.append('"')
    }
}
