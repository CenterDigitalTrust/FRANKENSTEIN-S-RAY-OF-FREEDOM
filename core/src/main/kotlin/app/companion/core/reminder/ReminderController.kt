package app.companion.core.reminder

import app.companion.core.record.AppLogger
import app.companion.core.record.LogCode
import app.companion.core.time.Clock
import app.companion.core.time.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Исполнитель эффектов на устройстве (будильники, уведомление). Эффекты [ReminderEffect.Log] сюда не попадают. */
fun interface ReminderEffects {
    suspend fun execute(effects: List<ReminderEffect>)
}

/** Время_вечернего_диалога и часовой пояс устройства. */
data class ReminderSettings(val time: LocalTime = ReminderPolicy.DEFAULT_TIME, val zone: ZoneId)

/** Ближайший ожидаемый показ: для таймера Sensor_Service (12.25). */
data class ReminderKeyAt(val key: ReminderKey, val at: Instant)

/**
 * Оркестрация Вечернего_напоминания без Android: состояние [ReminderPolicy], Журнал_напоминаний и эффекты.
 * Все события обрабатываются последовательно под [mutex]. Сбой хранилища не мешает показу: состояние
 * ведётся в памяти, сбой пишется в журнал приложения только кодом.
 */
class ReminderController(
    private val store: ReminderLogStore,
    private val effects: ReminderEffects,
    private val settings: () -> ReminderSettings,
    private val clock: Clock,
    private val logger: AppLogger = AppLogger.None,
) {
    private val mutex = Mutex()
    private var state: ReminderState? = null
    private var log: ReminderLog? = null

    /** `true`, если при последней загрузке журнал прочитать не удалось. */
    private var loadFailed = false

    private val planned = MutableStateFlow<ReminderKeyAt?>(null)

    /** Следующий ожидаемый показ или `null`, если показ сейчас не ожидается. */
    val nextPlanned: StateFlow<ReminderKeyAt?> = planned.asStateFlow()

    /** Текущее состояние (для экранов и тестов). */
    suspend fun current(): ReminderState? = mutex.withLock { state }

    /** Запуск процесса, смена пояса, времени, разрешения или Времени_вечернего_диалога. */
    suspend fun replan() = mutex.withLock { replanLocked() }

    /**
     * Срабатывание показа [key] от AlarmManager или таймера Sensor_Service. Показ сначала занимается в
     * хранилище: второй источник получает отказ и ничего не показывает (12.25). Возвращает `true`, если показано.
     */
    suspend fun fire(key: ReminderKey): Boolean = mutex.withLock {
        ensureLoaded()
        val s = settings()
        val st = state ?: return@withLock false
        if (expectedKey(st) != key) {
            // Журнал не прочитался при запуске процесса будильником: доверяем будильнику первого показа.
            val lenient = loadFailed && st is ReminderState.Scheduled && key.ordinal == 1 && key.day.isBefore(st.day)
            if (!lenient) return@withLock false
            adopt(key.day, s)
        }
        val claimed = try {
            store.claimShow(key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(LogCode.REMINDER_STORE_FAILED, OP_CLAIM)
            true // повтор в этом процессе отсекает автомат: ожидаемый ключ после показа меняется
        }
        if (!claimed) {
            logger.info(LogCode.REMINDER_DUPLICATE_SUPPRESSED, key.ordinal.toLong())
            return@withLock false
        }
        transition(ReminderEvent.Fire(key), s)
    }

    /** «Отложить на 1 час» в напоминании [key] (12.19). */
    suspend fun onSnooze(key: ReminderKey): Boolean = onShown(key, ReminderEvent.Snooze)

    /** «Начать» или нажатие на напоминание [key] (12.1). */
    suspend fun onStart(key: ReminderKey): Boolean = onShown(key, ReminderEvent.Start)

    /** Напоминание [key] смахнуто. */
    suspend fun onDismiss(key: ReminderKey): Boolean = onShown(key, ReminderEvent.Dismiss)

    /**
     * Вечерний диалог начат любым путём (12.22): оставшиеся напоминания текущих суток отменяются, итог «начат».
     * Напоминание будущих суток не трогается.
     */
    suspend fun onDialogueStarted(): Boolean = mutex.withLock {
        ensureLoaded()
        val s = settings()
        val now = clock.now()
        val today = now.atZone(s.zone).toLocalDate()
        val st = state
        if (st != null && !st.isFinal() && !st.day.isAfter(today)) {
            return@withLock transition(ReminderEvent.DialogueStarted, s)
        }
        // Текущее состояние уже относится к завтра; сегодняшние сутки могли остаться без итога.
        val todayLog = load(today) ?: return@withLock false
        if (todayLog.outcome != null) return@withLock false
        persist(ReminderLogs.apply(todayLog, ReminderLogEntry.Outcome(ReminderOutcome.STARTED, Timestamp.of(now, s.zone), null)))
        true
    }

    /**
     * Забывает состояние в памяти: после «Удалить все данные» (15.6) или когда напоминания выключены, потому что
     * согласие не действует. Будильники и уведомление отменяет вызывающий. Следующий [replan] читает журнал заново,
     * поэтому удалённые сутки не возвращаются в хранилище из памяти.
     */
    suspend fun reset() = mutex.withLock {
        state = null
        log = null
        loadFailed = false
        planned.value = null
    }

    /** Будильник срока итога суток [day] (12.21). */
    suspend fun onDeadline(day: LocalDate): Boolean = mutex.withLock {
        ensureLoaded()
        if (state?.day != day) return@withLock false
        transition(ReminderEvent.DeadlineReached, settings())
    }

    private suspend fun onShown(key: ReminderKey, event: ReminderEvent): Boolean = mutex.withLock {
        ensureLoaded()
        val st = state as? ReminderState.Shown ?: return@withLock false
        if (ReminderKey(st.day, st.ordinal) != key) return@withLock false
        transition(event, settings())
    }

    private suspend fun ensureLoaded() {
        if (state == null) replanLocked()
    }

    private suspend fun replanLocked() {
        val s = settings()
        val now = clock.now()
        val inMemory = state?.takeUnless { it.isFinal() }?.let { st -> log?.let { st to it } }
        val active = inMemory ?: restore(now, s.zone)
        if (active == null) {
            val today = now.atZone(s.zone).toLocalDate()
            planDay(ReminderPolicy.dayToPlan(now, s.time, s.zone, load(today)), s, cancel = null)
            return
        }
        val (st, l) = active
        state = st
        log = l
        val due = ReminderPolicy.deadline(st, s.zone)
        if (due != null && !now.isBefore(due)) {
            transition(ReminderEvent.DeadlineReached, s)
            return
        }
        if (st is ReminderState.Scheduled && ReminderPolicy.firstFireAt(st.day, s.time, s.zone) != st.firstAt) {
            // Новое время или пояс действует на сутки, напоминание которых ещё не показано.
            val today = now.atZone(s.zone).toLocalDate()
            val todayLog = if (l.day == today) l else load(today)
            planDay(ReminderPolicy.dayToPlan(now, s.time, s.zone, todayLog), s, cancel = ReminderKey(st.day, 1))
            return
        }
        effects.execute(restoreEffects(st, s.zone))
        publish()
    }

    /** Незавершённые сутки из журнала (вчера — отложение через полночь, затем сегодня); просроченные закрываются. */
    private suspend fun restore(now: Instant, zone: ZoneId): Pair<ReminderState, ReminderLog>? {
        val today = now.atZone(zone).toLocalDate()
        for (day in listOf(today.minusDays(1), today)) {
            val l = load(day) ?: continue
            if (l.outcome != null) continue
            val st = ReminderLogs.stateOf(l, zone)
            val due = ReminderPolicy.deadline(st, zone)
            if (due != null && !now.isBefore(due)) {
                val (_, effs) = ReminderPolicy.reduce(st, ReminderEvent.DeadlineReached, now, zone)
                var closed = l
                effs.filterIsInstance<ReminderEffect.Log>().forEach { closed = ReminderLogs.apply(closed, it.entry) }
                effects.execute(effs.filterNot { it is ReminderEffect.Log })
                persist(closed)
                continue
            }
            return st to l
        }
        return null
    }

    private suspend fun planDay(day: LocalDate, s: ReminderSettings, cancel: ReminderKey?) {
        val (st, effs) = ReminderPolicy.plan(day, s.time, s.zone)
        val l = ReminderLogs.create(day, s.zone, (st as ReminderState.Scheduled).firstAt)
        state = st
        log = l
        val all = if (cancel != null && cancel != ReminderKey(day, 1)) listOf(ReminderEffect.CancelAlarm(cancel)) + effs else effs
        effects.execute(all)
        persist(l)
        publish()
    }

    /** Состояние без журнала при сбое чтения: сутки [day] с первым показом по настройкам. */
    private fun adopt(day: LocalDate, s: ReminderSettings) {
        val first = ReminderPolicy.firstFireAt(day, s.time, s.zone)
        state = ReminderState.Scheduled(day, first)
        log = ReminderLogs.create(day, s.zone, first)
    }

    /** Переход автомата: эффекты, журнал, после итога — план следующих суток. */
    private suspend fun transition(event: ReminderEvent, s: ReminderSettings): Boolean {
        val st = state ?: return false
        val now = clock.now()
        val (next, effs) = ReminderPolicy.reduce(st, event, now, s.zone)
        if (effs.isEmpty()) return false
        var l = log ?: ReminderLogs.create(st.day, s.zone, now)
        effs.filterIsInstance<ReminderEffect.Log>().forEach { l = ReminderLogs.apply(l, it.entry) }
        state = next
        log = l
        effects.execute(effs.filterNot { it is ReminderEffect.Log })
        persist(l)
        if (next.isFinal()) {
            val today = now.atZone(s.zone).toLocalDate()
            val todayLog = if (l.day == today) l else load(today)
            planDay(ReminderPolicy.dayToPlan(now, s.time, s.zone, todayLog), s, cancel = null)
        } else {
            publish()
        }
        return true
    }

    private fun restoreEffects(st: ReminderState, zone: ZoneId): List<ReminderEffect> {
        val alarm = expectedKey(st)?.let { key -> nextAt(st)?.let { ReminderEffect.ScheduleAlarm(key, it) } }
        val deadline = ReminderPolicy.deadline(st, zone)?.let { ReminderEffect.ScheduleDeadline(st.day, it) }
        return listOfNotNull(alarm, deadline)
    }

    private fun publish() {
        val st = state
        val key = st?.let { expectedKey(it) }
        val at = st?.let { nextAt(it) }
        planned.value = if (key != null && at != null) ReminderKeyAt(key, at) else null
    }

    private suspend fun load(day: LocalDate): ReminderLog? = try {
        store.get(day).also { loadFailed = false }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        loadFailed = true
        logger.warn(LogCode.REMINDER_STORE_FAILED, OP_GET)
        null
    }

    private suspend fun persist(l: ReminderLog) {
        try {
            store.upsert(l)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(LogCode.REMINDER_STORE_FAILED, OP_UPSERT)
        }
    }

    private companion object {
        const val OP_CLAIM = 1L
        const val OP_GET = 2L
        const val OP_UPSERT = 3L

        fun ReminderState.isFinal() = this is ReminderState.Started || this is ReminderState.Missed

        fun expectedKey(st: ReminderState): ReminderKey? = when (st) {
            is ReminderState.Scheduled -> ReminderKey(st.day, 1)
            is ReminderState.Snoozed -> ReminderKey(st.day, st.snoozesUsed + 1)
            else -> null
        }

        fun nextAt(st: ReminderState): Instant? = when (st) {
            is ReminderState.Scheduled -> st.firstAt
            is ReminderState.Snoozed -> st.nextAt
            else -> null
        }
    }
}
