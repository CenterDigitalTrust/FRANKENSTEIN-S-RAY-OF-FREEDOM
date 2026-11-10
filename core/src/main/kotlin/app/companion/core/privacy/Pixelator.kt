package app.companion.core.privacy

import kotlin.math.roundToInt

/**
 * Пикселизация областей лиц (6.1) на простом буфере ARGB (`IntArray`, построчно, `frameW * frameH`).
 * Использует только положение и размер рамок (6.10).
 */
class Pixelator(private val blocksAcross: Int = DEFAULT_BLOCKS_ACROSS) {

    init {
        require(blocksAcross >= 1) { "blocksAcross must be >= 1" }
    }

    /** Расширяет рамку на 20 % по ширине и высоте (поровну с двух сторон) с обрезкой по краям кадра. */
    fun expand(box: FaceBox, frameW: Int, frameH: Int): FaceBox {
        val extraW = (box.width * EXPAND_FRACTION).roundToInt()
        val extraH = (box.height * EXPAND_FRACTION).roundToInt()
        val left = (box.left - extraW / 2).coerceIn(0, frameW)
        val top = (box.top - extraH / 2).coerceIn(0, frameH)
        val right = (box.right + (extraW - extraW / 2)).coerceIn(left, frameW)
        val bottom = (box.bottom + (extraH - extraH / 2)).coerceIn(top, frameH)
        return FaceBox(left, top, right - left, bottom - top)
    }

    /**
     * Заполняет каждый квадратный блок области [region] средним цветом блока; изменяет [pixels] на месте.
     * Сторона блока — `ceil(region.width / blocksAcross)`, крайние блоки могут быть неполными.
     * Область обрезается по краям кадра; пиксели вне области не меняются.
     */
    fun pixelate(pixels: IntArray, frameW: Int, frameH: Int, region: FaceBox) {
        require(frameW >= 0 && frameH >= 0 && pixels.size == frameW * frameH) { "pixels size must be frameW * frameH" }
        val x0 = region.left.coerceIn(0, frameW)
        val y0 = region.top.coerceIn(0, frameH)
        val x1 = region.right.coerceIn(x0, frameW)
        val y1 = region.bottom.coerceIn(y0, frameH)
        if (x1 == x0 || y1 == y0) return
        val block = maxOf(1, (region.width + blocksAcross - 1) / blocksAcross)
        var by = y0
        while (by < y1) {
            val byEnd = minOf(by + block, y1)
            var bx = x0
            while (bx < x1) {
                val bxEnd = minOf(bx + block, x1)
                fillAverage(pixels, frameW, bx, by, bxEnd, byEnd)
                bx = bxEnd
            }
            by = byEnd
        }
    }

    /** Пикселизирует все лица не меньше 32×32 пикселей (6.1), каждое в расширенной рамке; меньшие пропускаются. */
    fun anonymize(pixels: IntArray, frameW: Int, frameH: Int, faces: List<FaceBox>) {
        for (face in faces) {
            if (face.width < MIN_FACE_PX || face.height < MIN_FACE_PX) continue
            pixelate(pixels, frameW, frameH, expand(face, frameW, frameH))
        }
    }

    private fun fillAverage(pixels: IntArray, frameW: Int, x0: Int, y0: Int, x1: Int, y1: Int) {
        var a = 0L; var r = 0L; var g = 0L; var b = 0L
        for (y in y0 until y1) for (x in x0 until x1) {
            val p = pixels[y * frameW + x]
            a += (p ushr 24) and 0xFF
            r += (p ushr 16) and 0xFF
            g += (p ushr 8) and 0xFF
            b += p and 0xFF
        }
        val n = (x1 - x0).toLong() * (y1 - y0)
        val avg = ((a / n).toInt() shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
        for (y in y0 until y1) pixels.fill(avg, y * frameW + x0, y * frameW + x1)
    }

    companion object {
        const val DEFAULT_BLOCKS_ACROSS = 6
        const val MIN_FACE_PX = 32
        const val EXPAND_FRACTION = 0.2
    }
}
