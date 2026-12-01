package app.companion.screens

import app.companion.core.crypto.RecordCipherException
import app.companion.core.record.SessionStore
import app.companion.data.crypto.KeyUnavailableException
import app.companion.ui.keys.RecordsReadability
import kotlinx.coroutines.CancellationException

/**
 * Проверка 15.11: читаются ли сохранённые Записи_сессий. Список заголовков читается без расшифровки,
 * затем расшифровывается одна запись — самая старая. Её почти наверняка зашифровал прежний ключ: если ключ
 * пропал и шифрование создало новый, новые записи читаются, а старые нет, и проверка самой новой записи
 * этого бы не заметила.
 *
 * `false` (записи нельзя прочитать): `KeyUnavailableException` (ключа нет или он недействителен, например
 * после смены блокировки экрана) или [RecordCipherException] (запись не расшифровывается этим ключом).
 * `true`: записей нет, запись прочитана или ошибка не связана с ключом (база, формат записи) — такие ошибки
 * показывают экраны записей. Проверка ничего не удаляет.
 */
class RecordsKeyProbe(private val store: SessionStore) : RecordsReadability {

    override suspend fun readable(): Boolean {
        val oldest = attempt { store.list().minByOrNull { it.startedAt.epochSeconds } } ?: return true
        return try {
            store.get(oldest.id)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: KeyUnavailableException) {
            false
        } catch (e: RecordCipherException) {
            false
        } catch (e: Exception) {
            true
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
