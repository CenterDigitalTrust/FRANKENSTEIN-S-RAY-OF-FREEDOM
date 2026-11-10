package app.companion.core.camera

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe

class FrameThrottleTest : StringSpec({

    /** Моменты пропущенных Кадров для входного потока [inputFps] за [durationMs]. */
    fun accepted(throttle: FrameThrottle, inputFps: Int, durationMs: Long, startMs: Long = 0): List<Long> {
        val out = mutableListOf<Long>()
        var k = 0L
        while (true) {
            val t = startMs + k * 1000 / inputFps
            if (t >= startMs + durationMs) break
            if (throttle.accept(t)) out += t
            k++
        }
        return out
    }

    fun maxMinPer10s(times: List<Long>, endMs: Long): Pair<Int, Int> {
        var max = 0
        var min = Int.MAX_VALUE
        var s = 0L
        while (s + 10_000 <= endMs) {
            val n = times.count { it >= s && it < s + 10_000 }
            max = maxOf(max, n); min = minOf(min, n)
            s += 100
        }
        return max to min
    }

    "default target is 2 fps" {
        FrameThrottle().targetFps shouldBe 2
    }

    "2 fps from a 30 fps stream: about 20 frames per 10 s, within 1..5 fps on any window" {
        val times = accepted(FrameThrottle(2), inputFps = 30, durationMs = 60_000)
        val (max, min) = maxMinPer10s(times, 60_000)
        max shouldBeInRange 10..50
        min shouldBeInRange 10..50
        times.count { it < 10_000 } shouldBeInRange 19..21
    }

    "1 fps (battery economy) from a 30 fps stream: about 10 frames per 10 s" {
        val times = accepted(FrameThrottle(FrameThrottle.ECONOMY_FPS), inputFps = 30, durationMs = 60_000)
        val (max, min) = maxMinPer10s(times, 60_000)
        max shouldBeInRange 10..50
        min shouldBeInRange 10..50
        times.count { it < 10_000 } shouldBeInRange 9..11
    }

    "input exactly at target rate with jitter loses no frames" {
        val throttle = FrameThrottle(1)
        val times = listOf(0L, 999, 2001, 2998, 4002, 4999, 6003)
        times.all { throttle.accept(it) } shouldBe true
    }

    "setTarget switches rate and clamps to 1..5" {
        val throttle = FrameThrottle(2)
        accepted(throttle, 30, 10_000).size shouldBeInRange 19..21
        throttle.setTarget(1)
        accepted(throttle, 30, 10_000, startMs = 10_000).size shouldBeInRange 9..11
        throttle.setTarget(2)
        throttle.targetFps shouldBe 2
        throttle.setTarget(0)
        throttle.targetFps shouldBe 1
        throttle.setTarget(99)
        throttle.targetFps shouldBe 5
    }
})
