package app.companion.data.export

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExportFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun writesFileAndKeepsOnlyLatestExport() {
        val dir = File(tmp.root, "export")
        val first = ExportFiles.replace(dir, "a.json", byteArrayOf(1, 2))
        assertArrayEquals(byteArrayOf(1, 2), first.readBytes())

        val second = ExportFiles.replace(dir, "b.json", byteArrayOf(3))
        assertArrayEquals(byteArrayOf(3), second.readBytes())
        assertEquals(listOf("b.json"), dir.list()!!.toList())

        // Повторный экспорт в ту же секунду заменяет файл.
        ExportFiles.replace(dir, "b.json", byteArrayOf(4))
        assertArrayEquals(byteArrayOf(4), second.readBytes())
        assertEquals(listOf("b.json"), dir.list()!!.toList())
    }

    @Test
    fun clearRemovesExportDirectory() {
        val dir = File(tmp.root, "export")
        ExportFiles.replace(dir, "a.json", byteArrayOf(1))
        assertTrue(ExportFiles.clear(dir))
        assertFalse(dir.exists())
        assertTrue(ExportFiles.clear(dir))
    }
}
