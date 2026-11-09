package app.companion.core.risk

import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** Причина подавления Подсказки (10.12). */
enum class SuppressionReason { SCENARIO_REPEAT, HOURLY_LIMIT, USER_DISMISSED }

/** Решение ограничителя частоты. */
sealed interface RateDecision {
    data object Allowed : RateDecision
    data class Suppressed(val reason: SuppressionReason) : RateDecision
}

/**
 * Ограничения частоты Подсказок ниже красного Уровня (10.5, 10.6, 10.10, 10.12, 10.13).
 *
 * Учитываются только завершённые произнесения ([onCompleted]); «не произнесено» сюда
 * не передаётся и ни на что не влияет (10.13). Красный Уровень всегда разрешён и не
 * учитывается в лимитах (18.9). Окна полуоткрытые: ограничение действует, пока
 * с отсчётного момента прошло строго меньше заданной длительности.
 *
 * Не потокобезопасен: вызывается из одного потока Risk_Agent.
 */
class PromptRateLimiter(
    repeatCooldown: Duration = 600.seconds,
    private val hourlyLimit: Int = 6,
    window: Duration = 60.minutes,
    dismissCooldown: Duration = 1800.seconds,
    dismissWindow: Duration = 30.seconds,
) {
    private val repeatCooldown = repeatCooldown.toJavaDuration()
    private val window = window.toJavaDuration()
    private val dismissCooldown = dismissCooldown.toJavaDuration()
    private val dismissWindow = dismissWindow.toJavaDuration()

    /** Время последнего завершённого произнесения по Сценарию (только ниже красного). */
    private val lastCompleted = HashMap<ScenarioId, Instant>()

    /** Время распознанной команды отклонения по Сценарию. */
    private val dismissedAt = HashMap<ScenarioId, Instant>()

    /** Времена завершённых произнесений ниже красного, по возрастанию. */
    private val completions = ArrayDeque<Instant>()

    fun check(id: ScenarioId, level: Level, now: Instant): RateDecision {
        if (level == Level.RED) return RateDecision.Allowed
        prune(now)
        dismissedAt[id]?.let { if (within(it, now, dismissCooldown)) return suppressed(SuppressionReason.USER_DISMISSED) }
        lastCompleted[id]?.let { if (within(it, now, repeatCooldown)) return suppressed(SuppressionReason.SCENARIO_REPEAT) }
        val inWindow = completions.count { within(it, now, window) }
        if (inWindow >= hourlyLimit) return suppressed(SuppressionReason.HOURLY_LIMIT)
        return RateDecision.Allowed
    }

    /** Voice_Output завершил произнесение Подсказки. Красный Уровень не учитывается. */
    fun onCompleted(id: ScenarioId, level: Level, at: Instant) {
        if (level == Level.RED) return
        lastCompleted[id] = maxOf(at, lastCompleted[id] ?: at)
        // Сохраняем порядок по времени, даже если события пришли не по порядку.
        val idx = completions.indexOfFirst { it.isAfter(at) }
        if (idx < 0) completions.addLast(at) else completions.add(idx, at)
    }

    /**
     * Пользователь произнёс команду отклонения. Действует, только если она прозвучала
     * не позднее [dismissWindow] после завершения последней Подсказки по Сценарию (10.10).
     * Возвращает `true`, если отклонение принято.
     */
    fun onDismissed(id: ScenarioId, at: Instant): Boolean {
        val last = lastCompleted[id] ?: return false
        if (!canDismiss(last, at)) return false
        dismissedAt[id] = at
        return true
    }

    /** Команда отклонения в пределах окна после завершения произнесения (включительно). */
    fun canDismiss(lastCompletedAt: Instant, now: Instant): Boolean =
        !now.isBefore(lastCompletedAt) && !now.isAfter(lastCompletedAt.plus(dismissWindow))

    private fun within(start: Instant, now: Instant, length: java.time.Duration): Boolean =
        !now.isBefore(start) && now.isBefore(start.plus(length))

    private fun suppressed(reason: SuppressionReason) = RateDecision.Suppressed(reason)

    /** Удаляет записи, которые уже не влияют ни на одно ограничение. */
    private fun prune(now: Instant) {
        while (completions.isNotEmpty() && !completions.first().plus(window).isAfter(now)) completions.removeFirst()
        lastCompleted.entries.removeAll { (_, t) ->
            !t.plus(repeatCooldown).isAfter(now) && !t.plus(dismissWindow).isAfter(now)
        }
        dismissedAt.entries.removeAll { (_, t) -> !t.plus(dismissCooldown).isAfter(now) }
    }
}
