package app.companion.data.erase

import app.companion.core.record.SessionStore
import app.companion.core.reminder.ReminderLogStore
import app.companion.data.crypto.KeystoreKeys
import app.companion.data.export.RecordExporter
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.DataStoreAudioDeviceAnswers
import app.companion.data.settings.SecretStore
import app.companion.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Шаги «Удалить все данные» (15.6) в порядке выполнения. */
enum class EraseStep {
    /** Записи_сессий с Рекомендациями, отметки плана и журналы открытых записей. */
    RECORDS,
    REMINDER_LOGS,
    EXPORT_FILES,

    /** API_ключ, номера Куратора и Доверенного_лица и ключ шифрования секретов. */
    SECRETS,
    CONSENT,

    /** Ответы «Это наушники или очки?» об аудиоустройствах (8.3). */
    AUDIO_DEVICES,

    /** Ключ шифрования Записей и ключ подписи Итогов_дня в Android Keystore. */
    KEYSTORE_KEYS,

    /** Последний шаг: без Выбранного_языка Companion_App открывается как при первом запуске (19.2). */
    SETTINGS,
}

/** Итог удаления. Шаги из [failed] не выполнены; повторный вызов безопасен, все шаги идемпотентны. */
data class EraseReport(val failed: Set<EraseStep>) {
    val complete: Boolean get() = failed.isEmpty()
}

/**
 * «Удалить все данные» (15.6) и удаление всех Записей_сессий после отзыва согласия (1.9).
 *
 * Выполняются все шаги [EraseStep] по порядку, даже если какой-то не удался: Пользователь просил удалить
 * всё, поэтому удаляется всё, что можно. Если шаг не удался, результат `false` и Пользователь может повторить.
 * Подтверждение спрашивает UI до вызова.
 *
 * Сигнатуры [deleteAllRecords] и [deleteAllData] совпадают с `DataEraser` из `:ui`, адаптер в `:app` —
 * делегирование двух методов. После `true` из [deleteAllData] `:app` возвращает приложение к первому запуску.
 */
class AllDataEraser(
    private val sessions: SessionStore,
    private val reminderLogs: ReminderLogStore,
    private val exportFiles: suspend () -> Boolean,
    private val secrets: suspend () -> Boolean,
    private val consent: suspend () -> Boolean,
    private val audioDevices: suspend () -> Boolean,
    private val keystoreKeys: () -> Boolean,
    private val settings: suspend () -> Unit,
) {

    constructor(
        sessions: SessionStore,
        reminderLogs: ReminderLogStore,
        exporter: RecordExporter,
        secrets: SecretStore,
        consent: ConsentRepository,
        audioDevices: DataStoreAudioDeviceAnswers,
        keys: KeystoreKeys,
        settings: SettingsRepository,
    ) : this(
        sessions, reminderLogs, exporter::clear, secrets::clear, consent::clear, audioDevices::clear,
        keys::deleteAll, settings::clear,
    )

    /** Удаления не выполняются одновременно, например при двойном нажатии. */
    private val mutex = Mutex()

    /** Все Записи_сессий и файлы их экспорта (1.9). Настройки и ключи остаются. */
    suspend fun deleteAllRecords(): Boolean = mutex.withLock {
        val records = step { sessions.deleteAll(); true }
        val files = step { exportFiles() }
        records && files
    }

    suspend fun deleteAllData(): Boolean = erase().complete

    suspend fun erase(): EraseReport = mutex.withLock {
        val failed = EraseStep.entries.filterNot { step { perform(it) } }.toSet()
        EraseReport(failed)
    }

    private suspend fun perform(step: EraseStep): Boolean = when (step) {
        EraseStep.RECORDS -> { sessions.deleteAll(); true }
        EraseStep.REMINDER_LOGS -> { reminderLogs.deleteAll(); true }
        EraseStep.EXPORT_FILES -> exportFiles()
        EraseStep.SECRETS -> secrets()
        EraseStep.CONSENT -> consent()
        EraseStep.AUDIO_DEVICES -> audioDevices()
        EraseStep.KEYSTORE_KEYS -> keystoreKeys()
        EraseStep.SETTINGS -> { settings(); true }
    }

    private suspend fun step(block: suspend () -> Boolean): Boolean = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}
