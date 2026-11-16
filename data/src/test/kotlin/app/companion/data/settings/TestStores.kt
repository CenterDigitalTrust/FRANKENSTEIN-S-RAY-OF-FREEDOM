package app.companion.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/** DataStore на временном файле. [reopen] закрывает текущий экземпляр и открывает новый на том же файле. */
class TempPreferences(private val file: File) {
    private var job: Job = SupervisorJob()
    var store: DataStore<Preferences> = open()
        private set

    suspend fun reopen(): DataStore<Preferences> {
        job.cancelAndJoin()
        job = SupervisorJob()
        store = open()
        return store
    }

    suspend fun close() = job.cancelAndJoin()

    // Okio-хранилище: на Windows File.renameTo (FileStorage) не заменяет существующий файл,
    // а atomicMove заменяет. На Android замена через rename работает, там используется обычная фабрика.
    private fun open(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file.toOkioPath() },
            scope = CoroutineScope(Dispatchers.IO + job),
        )
}

/** Хранилище, где чтение работает, а любая запись падает, как при нехватке места. */
class FailingWrites(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
    override val data = delegate.data

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        throw IOException("disk full")
}
