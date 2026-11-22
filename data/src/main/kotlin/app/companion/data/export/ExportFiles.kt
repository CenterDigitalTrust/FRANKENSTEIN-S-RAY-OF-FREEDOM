package app.companion.data.export

import java.io.File
import java.io.IOException

/**
 * Файлы экспорта в каталоге `cacheDir/export/`. Каталог хранит только последний файл: незашифрованные
 * копии записей не накапливаются на устройстве.
 */
internal object ExportFiles {
    private const val TEMP_SUFFIX = ".tmp"

    /**
     * Записывает [bytes] в `dir/name` через временный файл и удаляет прежние файлы каталога.
     * При ошибке частичный файл удаляется. @throws IOException если записать не удалось.
     */
    fun replace(dir: File, name: String, bytes: ByteArray): File {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
        val target = File(dir, name)
        val temp = File(dir, name + TEMP_SUFFIX)
        try {
            temp.writeBytes(bytes)
            if (target.exists() && !target.delete()) throw IOException("cannot replace $target")
            if (!temp.renameTo(target)) throw IOException("cannot rename $temp")
        } catch (e: Exception) {
            temp.delete()
            target.delete()
            throw e
        }
        dir.listFiles()?.filter { it != target }?.forEach { it.deleteRecursively() }
        return target
    }

    /** Удаляет каталог экспорта целиком. true, если каталога больше нет. */
    fun clear(dir: File): Boolean = !dir.exists() || dir.deleteRecursively()
}
