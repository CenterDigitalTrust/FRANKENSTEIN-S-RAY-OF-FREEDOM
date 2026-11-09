package app.companion.core.filter

import app.companion.core.lang.ForbiddenCategory
import app.companion.core.lang.LanguageDetector
import app.companion.core.lang.LanguagePack
import app.companion.core.lang.PhraseMatcher
import app.companion.core.model.Language
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Причина отклонения текста (категория нарушения для записи замены, 17.7). */
sealed interface Violation {
    data class Forbidden(val category: ForbiddenCategory, val phrase: String) : Violation
    data class UnknownPhone(val digits: String) : Violation
    data class WrongLanguage(val detected: Language?) : Violation
    data object MissingAssumptionMarker : Violation
    data object Timeout : Violation

    /** Проверку невозможно выполнить (нет языкового набора, ошибка), 17.8. */
    data class Unavailable(val reason: String) : Violation
}

sealed interface FilterResult {
    data object Pass : FilterResult
    data class Reject(val violation: Violation) : FilterResult
}

data class FilterInput(
    val text: String,
    val type: TextType,
    val language: Language,
    val fromLlm: Boolean,
    /** 11.1: тексты LLM по жёлтому/оранжевому/красному Сценарию и вечерние о Сценарии. */
    val requireAssumptionMarker: Boolean,
)

/**
 * Последняя проверка любого текста перед показом или произнесением (17.1–17.5, 17.8, 11.1).
 * Порядок: запрещённые выражения → неизвестные номера → чужой язык → маркер предположения.
 */
class ResponseFilter(
    private val packs: Map<Language, LanguagePack>,
    private val detector: LanguageDetector,
    /** Нормализованные цифры: контакты помощи + Куратор + Доверенное_лицо. */
    private val allowedPhones: () -> Set<String>,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val scanner = PhoneNumberScanner()
    private val matchers = HashMap<Language, Matchers>()

    private class Matchers(
        val forbidden: List<Pair<ForbiddenCategory, PhraseMatcher>>,
        val markers: PhraseMatcher,
    )

    private fun matchers(language: Language): Matchers? = synchronized(matchers) {
        matchers[language] ?: packs[language]?.let { pack ->
            Matchers(
                forbidden = ForbiddenCategory.entries.map { it to PhraseMatcher(pack.lists.forbidden[it].orEmpty()) },
                markers = PhraseMatcher(pack.lists.assumptionMarkers),
            ).also { matchers[language] = it }
        }
    }

    /** Чистая синхронная проверка. */
    fun check(input: FilterInput): FilterResult {
        val m = matchers(input.language)
            ?: return FilterResult.Reject(Violation.Unavailable("no language pack: ${input.language}"))

        for ((category, matcher) in m.forbidden) {
            matcher.findAll(input.text).firstOrNull()?.let {
                return FilterResult.Reject(Violation.Forbidden(category, it))
            }
        }

        val allowed = allowedPhones().map(PhoneNumberScanner::normalize).toSet()
        scanner.scan(input.text).firstOrNull { it !in allowed }?.let {
            return FilterResult.Reject(Violation.UnknownPhone(it))
        }

        // 17.4: отклоняем только при уверенно определённом другом языке; null — не отклоняем.
        val detected = detector.detect(input.text)
        if (detected != null && detected != input.language) {
            return FilterResult.Reject(Violation.WrongLanguage(detected))
        }

        if (input.requireAssumptionMarker && !m.markers.containsAny(input.text)) {
            return FilterResult.Reject(Violation.MissingAssumptionMarker)
        }
        return FilterResult.Pass
    }

    /**
     * Проверка с бюджетом времени (17.5, 17.8): по истечении [budget] — `Reject(Timeout)`,
     * при ошибке проверки — `Reject(Unavailable)`. Непроверенный текст не пропускается никогда.
     */
    suspend fun checkWithin(input: FilterInput, budget: Duration = 300.milliseconds): FilterResult {
        val job = CoroutineScope(dispatcher).async { check(input) }
        return try {
            withTimeoutOrNull(budget) { job.await() } ?: run {
                job.cancel()
                FilterResult.Reject(Violation.Timeout)
            }
        } catch (e: CancellationException) {
            job.cancel()
            throw e
        } catch (e: Exception) {
            FilterResult.Reject(Violation.Unavailable(e.message ?: e::class.simpleName ?: "error"))
        }
    }
}
