package app.companion.core.escalation

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.record.EscalationEvent
import app.companion.core.record.RecordEvent
import app.companion.core.record.SessionRecorder
import app.companion.core.risk.Match
import app.companion.core.speech.DeliveryMode
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.RouteState
import app.companion.core.speech.SpeakResult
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
 * Действия по Уровню (18.1–18.6, 18.8, 18.10, 18.11, 18.14). Решения о наказании не принимает:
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
    /** Только `PRIVATE_ONLY`: Подсказки идут через `PromptOutput`, вечер — не здесь (8.3). */
    private val voice: VoiceOutput,
    /** Фактический маршрут вывода речи (8.3, конфликт 8). */
    private val route: () -> RouteState,
    private val calls: CallLauncher,
    private val recorder: SessionRecorder,
    private val curatorConsent: () -> Boolean,
    private val contacts: () -> HelpContacts,
    private val language: () -> Language,
    private val support: SupportPhraseScheduler,
    private val clock: Clock,
    private val scope: CoroutineScope,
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
     * Сразу после доставки Подсказки ([delivery]: конец речи или показ Тихого_уведомления_подсказки).
     * Зелёный и жёлтый: ничего дополнительно (18.1, 18.2). Красный обрабатывает [onRed].
     *
     * Оранжевый (18.3), если Куратор задан (18.11): уведомление с Кнопкой_звонка «Куратор» показывается сразу,
     * без ожидания (≤ 2 с). Предложение связаться звучит голосом через `speak(…, PRIVATE_ONLY)`, только если
     * Подсказка была произнесена и маршрут сейчас [RouteState.Private]. Иначе (Тихое_уведомление_подсказки:
     * нет Приватного_аудиовывода, громкость 0 %, движок не готов, ошибка речи) предложение передаётся текстом
     * в уведомлении. Если голосовое предложение не прозвучало целиком (RouteLost, ошибка), уведомление
     * обновляется тем же текстом; повторной речи нет.
     */
    suspend fun afterDelivered(match: Match, delivery: DeliveryMode, ctx: DialogueContext) {
        if (match.level != Level.ORANGE) return
        val buttons = policy.buttons(Level.ORANGE, contacts())
        if (buttons.isEmpty()) return
        val at = clock.timestamp()
        val offer = ctx.pack.templates.textOrNull(BaseModeTemplates.CURATOR_OFFER, ctx.addressForm)
        val byVoice = offer != null && delivery == DeliveryMode.SPOKEN && route() is RouteState.Private
        ui.showOrangeOffer(buttons, if (byVoice) null else offer)
        val episode = Episode(Level.ORANGE, match.scenario.id.value, buttons, CuratorNotifyStatus.NOT_ENABLED)
        mutex.withLock { current = episode }
        recordMain(episode, at)
        if (byVoice && speakPrivate(offer!!, ctx.language) != SpeakResult.Completed) {
            ui.showOrangeOffer(buttons, offer)
        }
    }

    private suspend fun speakPrivate(text: String, language: Language): SpeakResult = try {
        voice.speak(text, language, OutputRoute.PRIVATE_ONLY)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SpeakResult.Failed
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
