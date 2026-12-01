package app.companion

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Ресурсы Логотипа_организации без метаданных (24.4, 24.5). Рабочая папка теста — `app/`.
 * Разрешены только блоки PNG с изображением; любой другой блок (`eXIf`, `iTXt`, `tEXt`, `zTXt`,
 * `caBX` с C2PA, `iCCP` и т. д.) или файл JPEG/JFIF среди ресурсов логотипа роняет тест.
 */
private val ALLOWED_CHUNKS = setOf("IHDR", "PLTE", "tRNS", "IDAT", "IEND")
private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

private val APP_RES = File("src/main/res")
private val UI_RES = File("../ui/src/main/res")
private val DENSITIES = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")

/** Все файлы ресурсов логотипа: значки `ic_launcher*` в `:app` и `companion_logo*` в `:ui`, кроме XML. */
private fun logoFiles(): List<File> {
    fun scan(res: File, prefix: String): List<File> = res.listFiles().orEmpty()
        .filter { it.isDirectory && (it.name.startsWith("mipmap") || it.name.startsWith("drawable")) }
        .flatMap { dir -> dir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(prefix) } }
        .filterNot { it.extension == "xml" }
    return scan(APP_RES, "ic_launcher") + scan(UI_RES, "companion_logo")
}

/** Типы блоков PNG по порядку; бросает исключение, если файл не PNG, обрезан или CRC блока не сходится. */
internal fun pngChunkTypes(bytes: ByteArray): List<String> {
    require(bytes.size >= PNG_SIGNATURE.size && bytes.copyOf(PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE)) {
        "not a PNG signature"
    }
    val types = mutableListOf<String>()
    var pos = PNG_SIGNATURE.size
    while (pos < bytes.size) {
        require(pos + 12 <= bytes.size) { "truncated chunk at $pos" }
        val length = ((bytes[pos].toInt() and 0xFF) shl 24) or ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
            ((bytes[pos + 2].toInt() and 0xFF) shl 8) or (bytes[pos + 3].toInt() and 0xFF)
        require(length >= 0 && pos + 12 + length <= bytes.size) { "bad chunk length at $pos" }
        val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
        val crc = CRC32().apply { update(bytes, pos + 4, 4 + length) }.value
        val stored = bytes.readUInt32(pos + 8 + length)
        require(crc == stored) { "bad CRC in $type" }
        types += type
        pos += 12 + length
        if (type == "IEND") break
    }
    require(pos == bytes.size) { "data after IEND" }
    return types
}

private fun ByteArray.readUInt32(at: Int): Long = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (this[at + i].toLong() and 0xFF) }

/** Блоки, которых нет среди разрешённых; пустой список значит «только пиксели». */
internal fun forbiddenChunks(bytes: ByteArray): List<String> = pngChunkTypes(bytes).filterNot { it in ALLOWED_CHUNKS }

private fun isJpeg(file: File): Boolean {
    if (file.extension.lowercase() in setOf("jpg", "jpeg", "jfif", "jpe")) return true
    val head = file.inputStream().use { it.readNBytes(3) }
    return head.size == 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()
}

/** Синтетический PNG из заданных блоков для проверки самого разбора. */
private fun png(vararg chunks: Pair<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    val data = DataOutputStream(out)
    data.write(PNG_SIGNATURE)
    for ((type, body) in chunks) {
        data.writeInt(body.size)
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        data.write(typeBytes)
        data.write(body)
        data.writeInt(CRC32().apply { update(typeBytes); update(body) }.value.toInt())
    }
    return out.toByteArray()
}

private val IHDR = "IHDR" to ByteArray(13)
private val IDAT = "IDAT" to ByteArray(4)
private val IEND = "IEND" to ByteArray(0)

class LogoAssetsTest : FunSpec({
    test("every density has the adaptive foreground and both legacy icons, and the UI logo exists (24.1-24.3)") {
        val names = logoFiles().map { "${it.parentFile.name}/${it.name}" }
        val expected = DENSITIES.flatMap { d ->
            listOf("ic_launcher_foreground.png", "ic_launcher.png", "ic_launcher_round.png").map { "mipmap-$d/$it" }
        } + "drawable-nodpi/companion_logo.png"
        names shouldContainAll expected
    }

    test("logo resources contain no JPEG or JFIF files (24.4)") {
        logoFiles().filter(::isJpeg).map { it.path }.shouldBeEmpty()
    }

    test("logo PNG files contain only IHDR, PLTE, tRNS, IDAT and IEND chunks (24.4, 24.5)") {
        val files = logoFiles()
        files.size shouldBe DENSITIES.size * 3 + 1
        for (file in files) {
            withClue(file.path) {
                val types = pngChunkTypes(file.readBytes())
                types.first() shouldBe "IHDR"
                types.last() shouldBe "IEND"
                types.filterNot { it in ALLOWED_CHUNKS }.shouldBeEmpty()
            }
        }
    }

    test("chunk check rejects EXIF, XMP, C2PA, ICC and text chunks") {
        forbiddenChunks(png(IHDR, IDAT, IEND)).shouldBeEmpty()
        for (type in listOf("eXIf", "iTXt", "tEXt", "zTXt", "caBX", "iCCP", "pHYs")) {
            withClue(type) {
                forbiddenChunks(png(IHDR, type to "metadata".toByteArray(), IDAT, IEND)) shouldBe listOf(type)
            }
        }
        shouldThrow<IllegalArgumentException> { pngChunkTypes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())) }
    }

    test("adaptive icons use both layers and the manifest points at the launcher mipmaps (24.1)") {
        for (name in listOf("ic_launcher.xml", "ic_launcher_round.xml")) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(File(APP_RES, "mipmap-anydpi-v26/$name"))
            withClue(name) {
                doc.documentElement.tagName shouldBe "adaptive-icon"
                doc.getElementsByTagName("background").length shouldBe 1
                doc.getElementsByTagName("foreground").length shouldBe 1
            }
        }
        File(APP_RES, "values/ic_launcher_colors.xml").readText().contains("name=\"ic_launcher_background\"") shouldBe true
        val manifest = File("src/main/AndroidManifest.xml").readText()
        manifest.contains("android:icon=\"@mipmap/ic_launcher\"") shouldBe true
        manifest.contains("android:roundIcon=\"@mipmap/ic_launcher_round\"") shouldBe true
    }
})
