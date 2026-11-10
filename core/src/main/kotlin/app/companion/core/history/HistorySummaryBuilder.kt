package app.companion.core.history

import app.companion.core.model.Language
import app.companion.core.model.ScenarioId
import app.companion.core.scenario.ScenarioLibrary
import java.util.Locale

/**
 * Сводка_истории для вечернего диалога (20.3). Строится только из агрегатов [HistoryStats] и [Pattern]
 * (идентификаторы и названия Сценариев из Библиотеки, числа, оценки, доля выполненных Рекомендаций).
 * Реплики Пользователя и любые свободные тексты записей сюда не попадают.
 *
 * Детерминирована (20.5): все коллекции сортируются, числа форматируются с [Locale.ROOT].
 * Длина не больше [MAX_LENGTH]: строки, которые не помещаются, отбрасываются целиком.
 */
class HistorySummaryBuilder {

    fun build(stats: HistoryStats, patterns: List<Pattern>, library: ScenarioLibrary?, language: Language): String {
        val lines = mutableListOf<String>()
        val sortedPatterns = patterns.sortedWith(
            compareByDescending<Pattern> { it.countLast7Days }.thenBy { it.scenarioId.value },
        )
        lines += "Patterns (last 7 days, >= 3 triggers above green):" +
            if (sortedPatterns.isEmpty()) " none" else ""
        sortedPatterns.forEach { lines += "- ${label(it.scenarioId, library, language)}: ${it.countLast7Days}" }

        lines += "Average day rating (30 days): " + (stats.averageRating?.let { fmt(it) } ?: "n/a")
        lines += "Recommendations done (30 days): " +
            (stats.recommendationsDoneShare?.let { "${fmt(it * 100)}%" } ?: "n/a")

        lines += "By part of day: " + DayPart.entries.joinToString(", ") {
            "${it.name.lowercase()}=${stats.perDayPart[it] ?: 0}"
        }
        lines += "By weekday: " + stats.perWeekday.entries.sortedBy { it.key }.joinToString(", ") {
            "${it.key.name.lowercase().take(3)}=${it.value}"
        }.ifEmpty { "none" }

        val scenarios = stats.perScenario.entries.sortedWith(
            compareByDescending<Map.Entry<ScenarioId, Int>> { it.value }.thenBy { it.key.value },
        )
        lines += "Triggers by scenario (30 days):" + if (scenarios.isEmpty()) " none" else ""
        scenarios.forEach { lines += "- ${label(it.key, library, language)}: ${it.value}" }

        val out = StringBuilder()
        for (line in lines) {
            val add = if (out.isEmpty()) line else "\n$line"
            if (out.length + add.length > MAX_LENGTH) break
            out.append(add)
        }
        return out.toString()
    }

    private fun label(id: ScenarioId, library: ScenarioLibrary?, language: Language): String {
        val name = library?.byId(id)?.name?.let { it[language] ?: it[Language.EN] }
        return if (name.isNullOrBlank()) id.value else "${id.value} ${name.replace('\n', ' ')}"
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    companion object {
        const val MAX_LENGTH = 2000
    }
}
