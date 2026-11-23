package app.companion.core.escalation

import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.record.EscalationEvent
import app.companion.core.record.RecordEvent
import app.companion.core.record.SessionRecorder
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Действия по Уровню (18.1–18.6, 18.8, 18.10, 18.11). Решения о наказании не принимает:
 * серьёзные сигналы передаются живому человеку через Кнопки_звонка и, при согласии, уведомление Куратора.
 *
 * Записи эскалации содержат роли и статус уведомления, но не номера (18.10). Основное событие пишется,
 * когда известен итог уведомления Куратора; нажатия после этого пишутся отдельными событиями с той же
 * ролью в `pressedRoles`.
 *
 * Сборщики [HelpUi.userFeelsBetter] и [HelpUi.dialedRoles] запускаются в [scope] при создании.
 */
class EscalationManager(
    private val policy: EscalationPolicy,
    private val notifier: CuratorNotifier,
    private val ui: HelpUi,
    private val voice: VoiceOutput,
    private val calls: CallLauncher,
    private val recorder: SessionRecorder,
    private val curatorConsent: () -> Boolean,
    private val contacts: () -> HelpContacts,
    private val language: () -> Language,
    private val support: SupportPhraseScheduler,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val curatorOffer: (Language) -> String = CuratorOfferTexts::forLanguage,
    private val notifyTimeout: Duration = 10.seconds,
) {
    private class Episode(
        val level: Level,
        val scenarioId: String,
        val buttons: Set<ContactRole>,
        var status: CuratorNotifyStatus?,
        val pressedBeforeRecord: MutableList<ContactRole> = mutableListOf(),
        var recorded: Boolean = false,
    )

    private val mutex = Mutex()
    private var current: Episode? = null

    init {
        scope.launch { ui.dialedRoles.collect { onDial(it) } }
        scope.launch { ui.userFeelsBetter.collect { onFeelsBetter() } }
    }

    /**
     * Красный Уровень (18.4–18.6, 18.8). Экран помощи показывается до первой приостановки,
     * уведомление Куратора и запись события выполняются в [scope].
     */
    suspend fun onRed(scenario: Scenario, at: Timestamp) {
        val buttons = policy.buttons(Level.RED, contacts())
        val notify = curatorConsent() && notifier.available
        val initialStatus = if (notify) null else CuratorNotifyStatus.NOT_ENABLED
        ui.showRedHelp(buttons, initialStatus)
        support.start(scope)
        val episode = Episode(Level.RED, scenario.id.value, buttons, initialStatus)
        mutex.withLock { current = episode }

        scope.launch {
            if (notify) {
                val delivered = sendToCurator(scenarioName(scenario), at)
                val status = if (delivered) CuratorNotifyStatus.SENT else CuratorNotifyStatus.NOT_DELIVERED
                if (!delivered) ui.showCuratorNotNotified()
                mutex.withLock { episode.status = status }
            }
            recordMain(episode, at)
        }
    }

    /**
     * После окончания произнесения Подсказки. Зелёный и жёлтый: ничего дополнительно (18.1, 18.2).
     * Оранжевый: уведомление с кнопкой «Куратор» сразу и голосовое предложение (18.3), если Куратор задан (18.11).
     * Красный обрабатывает [onRed].
     */
    suspend fun afterSpoken(level: Level, scenario: Scenario) {
        if (level != Level.ORANGE) return
        val buttons = policy.buttons(Level.ORANGE, contacts())
        if (buttons.isEmpty()) return
        val at = clock.timestamp()
        ui.showOrangeOffer(buttons)
        val episode = Episode(Level.ORANGE, scenario.id.value, buttons, CuratorNotifyStatus.NOT_ENABLED)
        mutex.withLock { current = episode }
        recordMain(episode, at)
        val lang = language()
        // Только Приватный_аудиовывод (8.3); текст в уведомлении без наушников — задача 10.13.
        voice.speak(curatorOffer(lang), lang, OutputRoute.PRIVATE_ONLY)
    }

    private suspend fun sendToCurator(name: String, at: Timestamp): Boolean = try {
        withTimeout(notifyTimeout) { notifier.notify(name, at) }
    } catch (e: TimeoutCancellationException) {
        false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private suspend fun recordMain(episode: Episode, at: Timestamp) {
        val event = mutex.withLock {
            episode.recorded = true
            event(episode, at, episode.pressedBeforeRecord.toList())
        }
        recorder.append(RecordEvent.Escalation(event))
    }

    private suspend fun onDial(role: ContactRole) {
        support.stop()
        calls.dial(role)
        val late = mutex.withLock {
            val episode = current ?: return@withLock null
            if (role !in episode.buttons) return@withLock null
            if (episode.recorded) {
                event(episode, clock.timestamp(), listOf(role))
            } else {
                episode.pressedBeforeRecord += role
                null
            }
        }
        if (late != null) recorder.append(RecordEvent.Escalation(late))
    }

    private suspend fun onFeelsBetter() {
        support.stop()
    }

    private fun event(episode: Episode, at: Timestamp, pressed: List<ContactRole>) = EscalationEvent(
        at = at,
        level = episode.level,
        scenarioId = episode.scenarioId,
        shownButtons = episode.buttons.toList(),
        pressedRoles = pressed,
        curatorStatus = episode.status ?: CuratorNotifyStatus.NOT_DELIVERED,
    )

    private fun scenarioName(scenario: Scenario): String =
        scenario.name[language()] ?: scenario.name.values.firstOrNull() ?: scenario.id.value
}
