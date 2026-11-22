package app.companion.data.export

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.companion.core.record.SessionRecord
import app.companion.core.signing.SigningFailure
import app.companion.core.signing.SummarySigner
import app.companion.core.time.Clock
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Экспорт выбранных Записей_сессий (15.7): JSON-файл [RecordExportFile] в `cacheDir/export/` и системное
 * меню «Поделиться» (`ACTION_SEND` через `createChooser`). Файл создаётся только локально; приложение его
 * никуда не отправляет, получателя выбирает Пользователь в меню. Доступ получателю даёт [FileProvider]
 * временным разрешением на чтение одного URI.
 *
 * Сигнатура [export] совпадает с `RecordsExport` из `:ui`, поэтому в `:app` достаточно `RecordsExport { exporter.export(it) }`.
 *
 * `:app` регистрирует в манифесте провайдер (задача 27.1):
 * ```xml
 * <provider
 *     android:name="androidx.core.content.FileProvider"
 *     android:authorities="${applicationId}.export"
 *     android:exported="false"
 *     android:grantUriPermissions="true">
 *     <meta-data
 *         android:name="android.support.FILE_PROVIDER_PATHS"
 *         android:resource="@xml/companion_export_paths" />
 * </provider>
 * ```
 *
 * @param signer источник открытого ключа подписи Итогов_дня (на устройстве `KeystoreEcSigner`).
 * @param chooserTitle заголовок меню на Выбранном_языке; `null` — системный заголовок.
 */
class RecordExporter(
    context: Context,
    private val signer: SummarySigner,
    private val clock: Clock = Clock.System,
    private val chooserTitle: () -> CharSequence? = { null },
    private val io: CoroutineContext = Dispatchers.IO,
) {
    // Контекст приложения: экспортёр живёт дольше экрана и не должен удерживать Activity.
    private val context: Context = context.applicationContext
    private val main = this.context.mainExecutor.asCoroutineDispatcher()
    private val authority = this.context.packageName + AUTHORITY_SUFFIX
    private val dir: File get() = File(context.cacheDir, EXPORT_DIR)

    /**
     * Создаёт файл с [records] и открывает меню «Поделиться». `false`, если выбор пуст, файл создать
     * не удалось или меню открыть нельзя.
     */
    suspend fun export(records: List<SessionRecord>): Boolean {
        if (records.isEmpty()) return false
        val file = try {
            withContext(io) { write(records) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        return withContext(main) { share(file) }
    }

    /** Удаляет файлы экспорта («Удалить все данные», 15.6). true, если их больше нет. */
    suspend fun clear(): Boolean = withContext(io) { ExportFiles.clear(dir) }

    private fun write(records: List<SessionRecord>): File {
        val exportedAt = clock.timestamp()
        val key = if (RecordExportFile.needsPublicKey(records)) publicKeyOrNull() else null
        val bytes = RecordExportFile.encode(records, key, exportedAt)
        return ExportFiles.replace(dir, RecordExportFile.fileName(exportedAt), bytes)
    }

    /** Без ключа файл всё равно содержит записи, хеши и подписи; проверить подписи тогда нельзя. */
    private fun publicKeyOrNull(): ByteArray? = try {
        signer.publicKeyX509()
    } catch (e: SigningFailure) {
        null
    }

    private fun share(file: File): Boolean = try {
        val uri = FileProvider.getUriForFile(context, authority, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = RecordExportFile.MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, chooserTitle()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: IllegalArgumentException) {
        // Провайдер не зарегистрирован или файл вне путей `companion_export_paths`.
        false
    }

    companion object {
        /** Подкаталог `cacheDir`; совпадает с `res/xml/companion_export_paths.xml`. */
        const val EXPORT_DIR = "export"

        /** Authority провайдера: `applicationId + AUTHORITY_SUFFIX`. */
        const val AUTHORITY_SUFFIX = ".export"
    }
}
