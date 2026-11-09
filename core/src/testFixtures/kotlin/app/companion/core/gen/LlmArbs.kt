package app.companion.core.gen

import app.companion.core.LlmBehavior
import app.companion.core.lang.LanguagePack
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.LlmTimeouts
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map

/** Нейтральные слова для ответов модели, без запрещённых выражений и обвинений. */
private val NEUTRAL_WORDS: List<String> = listOf(
    "похоже", "вечер", "спокойно", "шаг", "план", "дорога", "дом", "можливо", "крок", "спокій",
    "perhaps", "calm", "step", "plan", "home",
)

/** Задержки около пределов 16.6 (3 с и 10 с) и короткие значения. */
private val BOUNDARY_DELAYS: List<Long> = listOf(LlmTimeouts.DAYTIME_MS, LlmTimeouts.EVENING_MS).flatMap {
    listOf(it - 1, it, it + 1)
} + listOf(0L, 1L, 50L)

fun Arb.Companion.neutralLlmText(): Arb<String> =
    Arb.list(Arb.element(NEUTRAL_WORDS), 1..8).map { it.joinToString(" ").replaceFirstChar(Char::uppercase) + "." }

/** Задержка в мс: граничные значения 3 с / 10 с или произвольная до 12 с. */
fun Arb.Companion.llmDelayMs(): Arb<Long> = Arb.choice(Arb.element(BOUNDARY_DELAYS), Arb.long(0L..12_000L))

/** Все словоформы Списка_запрещённых_выражений из языковых наборов. */
fun forbiddenExpressions(packs: Collection<LanguagePack>): List<String> =
    packs.flatMap { p -> p.lists.forbidden.values.flatten() }.distinct()

/**
 * Поведение [app.companion.core.FakeLlmClient]: нейтральный текст, Базовый_режим с причиной, исключение,
 * задержка около 3 с / 10 с и, если задан [forbidden], ответ с запрещённым выражением (23.5).
 */
fun Arb.Companion.llmBehavior(forbidden: List<String> = emptyList()): Arb<LlmBehavior> {
    val immediate = buildList<Arb<LlmBehavior>> {
        add(Arb.neutralLlmText().map { LlmBehavior.Text(it) })
        add(Arb.enum<BaseModeReason>().map { LlmBehavior.BaseMode(it) })
        add(Arb.element(listOf("timeout", "io", "parse")).map { LlmBehavior.Fail(IllegalStateException("fake LLM $it")) })
        if (forbidden.isNotEmpty()) {
            add(arbitrary {
                val expr = Arb.element(forbidden).bind()
                val prefix = Arb.neutralLlmText().bind().removeSuffix(".")
                LlmBehavior.Forbidden(expr, if (Arb.int(0..1).bind() == 0) "$prefix $expr." else "$expr $prefix.")
            })
        }
    }
    val base = Arb.choice(immediate)
    return Arb.choice(base, arbitrary { LlmBehavior.Delay(Arb.llmDelayMs().bind(), base.bind()) })
}
