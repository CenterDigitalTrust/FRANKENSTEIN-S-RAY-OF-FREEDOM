package app.companion.core.time

import java.time.ZonedDateTime

/** Время суток "ЧЧ:ММ" (24 часа) в часовом поясе отметки. Для LLM и Повестки_вечера. */
fun Timestamp.timeOfDay(): String {
    val local = ZonedDateTime.ofInstant(toInstant(), zone())
    return "%02d:%02d".format(local.hour, local.minute)
}
