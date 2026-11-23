package app.companion.core.speech

import app.companion.core.model.Language
import app.companion.core.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Доставка Подсказки по правилу приватного вывода (8.1, 8.3, 8.4, 8.7–8.9, 10.13).
 *
 * - [DeliveryPolicy] решает до начала речи по [route], [volumePercent] и `voice.readiness(language)`.
 * - `Silent(reason)` — сразу [SilentPromptNotifier.show], речь не запускается (8.7, 8.9, 8.12).
 * - `Speak` — `voice.speak(…, PRIVATE_ONLY)`: `Completed` → `Spoken`; `RouteLost` → тихое уведомление
 *   `ROUTE_LOST` (8.4); `Failed` или исключение синтеза → тихое уведомление `TTS_ERROR` (8.8);
 *   `NotStarted` → `NotDelivered` (10.13). Повторной речи нет ни в одном случае.
 * - Уведомление не опубликовано (`show == false`, исключение или дольше [showTimeout]) → `NotDelivered`.
 */
class PrivatePromptOutput(
    private val voice: VoiceOutput,
    private val route: () -> RouteState,
    private val volumePercent: () -> Int,
    private val silent: SilentPromptNotifier,
    private val clock: Clock,
    private val showTimeout: Duration = SHOW_TIMEOUT,
) : PromptOutput {

    override suspend fun deliver(text: String, language: Language): DeliveryResult {
        val decision = DeliveryPolicy.decide(route(), volumePercent(), voice.readiness(language))
        if (decision is DeliveryDecision.Silent) return showSilent(text, language, decision.reason)
        return when (speak(text, language)) {
            SpeakResult.Completed -> DeliveryResult.Spoken(clock.timestamp())
            SpeakResult.RouteLost -> showSilent(text, language, SilentReason.ROUTE_LOST)
            SpeakResult.Failed -> showSilent(text, language, SilentReason.TTS_ERROR)
            SpeakResult.NotStarted -> DeliveryResult.NotDelivered
        }
    }

    private suspend fun speak(text: String, language: Language): SpeakResult = try {
        voice.speak(text, language, OutputRoute.PRIVATE_ONLY)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SpeakResult.Failed
    }

    private suspend fun showSilent(text: String, language: Language, reason: SilentReason): DeliveryResult {
        val shown = try {
            withTimeout(showTimeout) { silent.show(text, language) }
        } catch (e: TimeoutCancellationException) {
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        return if (shown) DeliveryResult.SilentNotification(clock.timestamp(), reason) else DeliveryResult.NotDelivered
    }

    companion object {
        /** Предел публикации Тихого_уведомления_подсказки после решения или итога речи (8.4, 8.7–8.9). */
        val SHOW_TIMEOUT: Duration = 2.seconds
    }
}
