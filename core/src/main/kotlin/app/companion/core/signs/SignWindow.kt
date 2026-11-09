package app.companion.core.signs

import app.companion.core.model.SignId
import app.companion.core.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Скользящее окно Признаков (по умолчанию 10 с). Признак остаётся в окне, пока с его последнего
 * появления прошло меньше [windowMs]. Набор возвращается отсортированным по идентификатору,
 * поэтому порядок поступления не влияет на результат (10.8).
 */
class SignWindow(private val windowMs: Long = 10_000, private val clock: Clock) {
    init {
        require(windowMs > 0) { "windowMs must be > 0" }
    }

    private val lastSeen = mutableMapOf<SignId, Instant>()

    /** Добавляет Признаки, удаляет устаревшие, возвращает текущий набор. */
    fun add(signs: Set<SignId>): Set<SignId> {
        val now = clock.now()
        signs.forEach { lastSeen[it] = now }
        return evict(now)
    }

    /** Текущий набор без добавления новых Признаков. */
    fun current(): Set<SignId> = evict(clock.now())

    fun clear() {
        lastSeen.clear()
    }

    private fun evict(now: Instant): Set<SignId> {
        lastSeen.entries.removeIf { Duration.between(it.value, now).toMillis() >= windowMs }
        return lastSeen.keys.toSortedSet(compareBy { it.value })
    }
}
