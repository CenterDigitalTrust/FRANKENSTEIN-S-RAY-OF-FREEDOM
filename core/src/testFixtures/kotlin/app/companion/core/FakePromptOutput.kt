package app.companion.core

import app.companion.core.model.Language
import app.companion.core.speech.DeliveryMode
import app.companion.core.speech.DeliveryResult
import app.companion.core.speech.PromptOutput
import app.companion.core.speech.SilentReason
import app.companion.core.time.Clock
import kotlinx.coroutines.delay

/**
 * Программируемый [PromptOutput] для `RiskAgent` и `EscalationManager` (Property 74). Способ доставки берётся
 * из очереди [enqueue] по одному на вызов, при пустой очереди — [default]; `null` — [DeliveryResult.NotDelivered].
 * Отметка итога — `clock.timestamp()` после [durationMs] мс (`delay`, в `runTest` виртуальное время).
 */
class FakePromptOutput(
    private val clock: Clock,
    var default: DeliveryMode? = DeliveryMode.SPOKEN,
    var silentReason: SilentReason = SilentReason.NO_PRIVATE_ROUTE,
    var durationMs: Long = 0,
    private val now: () -> Long = { 0L },
) : PromptOutput {
    data class Delivery(val text: String, val language: Language, val atMs: Long, val result: DeliveryResult)

    private val lock = Any()
    private val queue = ArrayDeque<DeliveryMode?>()
    private val log = mutableListOf<Delivery>()

    /** Все доставки в порядке завершения. */
    val deliveries: List<Delivery> get() = synchronized(lock) { log.toList() }

    fun enqueue(vararg modes: DeliveryMode?): FakePromptOutput = apply { synchronized(lock) { queue.addAll(modes) } }

    override suspend fun deliver(text: String, language: Language): DeliveryResult {
        val mode = synchronized(lock) { if (queue.isEmpty()) default else queue.removeFirst() }
        val atMs = now()
        if (durationMs > 0) delay(durationMs)
        val result = when (mode) {
            DeliveryMode.SPOKEN -> DeliveryResult.Spoken(clock.timestamp())
            DeliveryMode.SILENT_NOTIFICATION -> DeliveryResult.SilentNotification(clock.timestamp(), silentReason)
            null -> DeliveryResult.NotDelivered
        }
        synchronized(lock) { log += Delivery(text, language, atMs, result) }
        return result
    }
}
