package app.companion.core.privacy

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class PixelatorTest : StringSpec({

    val pixelator = Pixelator()

    /** Кадр с уникальным цветом каждого пикселя. */
    fun frame(w: Int, h: Int) = IntArray(w * h) { i -> (0xFF shl 24) or ((i * 7919) and 0xFFFFFF) }

    fun inside(b: FaceBox, x: Int, y: Int) = x >= b.left && x < b.right && y >= b.top && y < b.bottom

    "expand grows a box by 20 % in width and height, centered" {
        pixelator.expand(FaceBox(100, 100, 50, 40), 640, 480) shouldBe FaceBox(95, 96, 60, 48)
    }

    "expand clamps to frame edges" {
        pixelator.expand(FaceBox(0, 0, 50, 50), 640, 480) shouldBe FaceBox(0, 0, 55, 55)
        pixelator.expand(FaceBox(600, 440, 40, 40), 640, 480) shouldBe FaceBox(596, 436, 44, 44)
    }

    "pixelate makes each block uniform and keeps pixels outside the region" {
        val w = 120; val h = 90
        val original = frame(w, h)
        val pixels = original.copyOf()
        val region = FaceBox(30, 20, 60, 48)
        pixelator.pixelate(pixels, w, h, region)
        val block = 10 // 60 / 6
        for (y in 0 until h) for (x in 0 until w) {
            if (!inside(region, x, y)) {
                pixels[y * w + x] shouldBe original[y * w + x]
            } else {
                val bx = region.left + (x - region.left) / block * block
                val by = region.top + (y - region.top) / block * block
                pixels[y * w + x] shouldBe pixels[by * w + bx]
            }
        }
        // 6 различных блоков по ширине.
        (0 until 6).map { pixels[region.top * w + region.left + it * block] }.toSet().size shouldBe 6
    }

    "block color is the average of the block" {
        val w = 6; val h = 1
        val pixels = intArrayOf(0xFF000000.toInt(), 0xFF0000FF.toInt(), 0, 0, 0, 0)
        Pixelator(blocksAcross = 3).pixelate(pixels, w, h, FaceBox(0, 0, 6, 1))
        pixels[0] shouldBe 0xFF00007F.toInt()
        pixels[1] shouldBe 0xFF00007F.toInt()
    }

    "anonymize ignores faces smaller than 32x32 and pixelates the expanded box of larger ones" {
        val w = 200; val h = 200
        val original = frame(w, h)
        val pixels = original.copyOf()
        val small = FaceBox(10, 10, 31, 40)
        val big = FaceBox(100, 100, 40, 40)
        pixelator.anonymize(pixels, w, h, listOf(small, big))
        val expanded = pixelator.expand(big, w, h)
        for (y in 0 until h) for (x in 0 until w) {
            if (!inside(expanded, x, y)) pixels[y * w + x] shouldBe original[y * w + x]
        }
        pixels[expanded.top * w + expanded.left] shouldBe pixels[(expanded.top + 1) * w + expanded.left + 1]
        (pixels[expanded.top * w + expanded.left] == original[expanded.top * w + expanded.left]) shouldBe false
    }
})
