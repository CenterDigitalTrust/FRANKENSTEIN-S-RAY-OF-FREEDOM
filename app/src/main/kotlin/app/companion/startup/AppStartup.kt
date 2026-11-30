package app.companion.startup

import android.content.Context
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.SessionStore
import app.companion.core.time.Clock
import app.companion.data.settings.SettingsRepository
import app.companion.data.work.RetentionWork
import app.companion.di.ApplicationScope
import app.companion.notifications.InterruptedSessionNotifier
import app.companion.core.model.Language
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Что делается при каждом запуске процесса (5.5, 14.10, 15.8), по порядку:
 * 1. `closeOpenRecordsAfterCrash`: открытые записи прошлого процесса закрываются с отметкой «прервано системой»
 *    и временем последнего события. Если среди них была Активная_сессия, показывается уведомление с предложением
 *    начать новую сессию и сообщение на главном экране (5.5).
 * 2. `RetentionWork.schedule`: удаление по сроку хранения сейчас и раз в 24 часа (15.8). Запуск после
 *    восстановления, чтобы восстановленные записи тоже подчинялись сроку хранения.
 */
@Singleton
class AppStartup @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val sessions: SessionStore,
    private val settings: SettingsRepository,
    private val clock: Clock,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val notifier = InterruptedSessionNotifier(context)
    private val _interrupted = MutableStateFlow(false)

    /** Прошлую Активную_сессию остановил Android, и Пользователь ещё не закрыл сообщение (5.5). */
    val interrupted: StateFlow<Boolean> = _interrupted.asStateFlow()

    fun run() {
        scope.launch {
            recover()
            RetentionWork.schedule(context)
        }
    }

    /** Пользователь закрыл сообщение на главном экране: уведомление тоже убирается. */
    fun onInterruptedSeen() {
        _interrupted.value = false
        notifier.cancel()
    }

    private suspend fun recover() {
        val recovered: List<RecordId> = guarded { sessions.closeOpenRecordsAfterCrash(clock.now()) } ?: return
        if (recovered.isEmpty()) return
        val ids = recovered.toSet()
        val sessionInterrupted = guarded {
            sessions.list().any { it.id in ids && it.kind == RecordKind.ACTIVE_SESSION }
        } ?: false
        if (!sessionInterrupted) return
        _interrupted.value = true
        val language = guarded { settings.current().language } ?: Language.EN
        notifier.show(language)
    }

    private suspend fun <T> guarded(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Ключ недоступен или база не читается: журналы остаются до следующего запуска (15.11, задача 27.4).
        null
    }
}
