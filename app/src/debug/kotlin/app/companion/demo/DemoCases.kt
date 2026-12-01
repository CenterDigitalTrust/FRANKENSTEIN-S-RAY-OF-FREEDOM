package app.companion.demo

import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.model.SignId

/**
 * Набор Признаков для показа подсказок и эскалации без реальной ситуации (задача 29.1, только debug).
 * [signs] взяты из Библиотеки_сценариев (`scenarios/Sxx-*.json`); [scenarioId] и [level] — то, что
 * должен выбрать `ScenarioMatcher` для этого набора (10.1). Совпадение проверяет `DemoCasesTest`.
 */
data class DemoCase(
    val key: String,
    val scenarioId: ScenarioId,
    val signs: Set<SignId>,
    val level: Level,
)

/** Демо-наборы по одному на Уровень, разные Сценарии: повтор Сценария подавляется на 10 минут (10.5). */
object DemoCases {
    /** S14 «Успех»: отказ от рискованного предложения, зелёный Уровень — похвала (18.1). */
    val REFUSED_OFFER = DemoCase("refused_offer", ScenarioId("S14"), signs("refused_offer"), Level.GREEN)

    /** S09 «Пустое время»: слова «нечем заняться», жёлтый Уровень — только Подсказка (18.2). */
    val EMPTY_TIME = DemoCase("empty_time", ScenarioId("S09"), signs("nothing_to_do_talk"), Level.YELLOW)

    /** S02 «Алкоголь»: предложение выпить — повышающий Признак, оранжевый Уровень (18.3). */
    val DRINK_OFFER = DemoCase("drink_offer", ScenarioId("S02"), signs("drink_offer"), Level.ORANGE)

    /** S04 «Конфликт, провокация»: повышенные голоса, оранжевый Уровень (18.3). */
    val CONFLICT = DemoCase("conflict", ScenarioId("S04"), signs("loud_voices"), Level.ORANGE)

    /** S11 «Срыв настроения»: возможно, сигнал опасности, красный Уровень — экран помощи (10.3, 18.4). */
    val DANGER_SIGNAL = DemoCase("danger_signal", ScenarioId("S11"), signs("danger_signal"), Level.RED)

    /** Порядок кнопок панели: от зелёного к красному. */
    val ALL: List<DemoCase> = listOf(REFUSED_OFFER, EMPTY_TIME, DRINK_OFFER, CONFLICT, DANGER_SIGNAL)

    private fun signs(vararg ids: String): Set<SignId> = ids.mapTo(LinkedHashSet()) { SignId(it) }
}
