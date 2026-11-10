package app.companion.core.camera

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class BatteryEconomyTest : StringSpec({

    "economy turns on below 15 % without charging" {
        val e = BatteryEconomy()
        e.update(15, charging = false) shouldBe false
        e.update(14, charging = false) shouldBe true
    }

    "state holds between 15 and 19 %" {
        val e = BatteryEconomy()
        e.update(17, charging = false) shouldBe false
        e.update(10, charging = false) shouldBe true
        e.update(15, charging = false) shouldBe true
        e.update(19, charging = false) shouldBe true
    }

    "economy turns off at 20 % or when charging" {
        val e = BatteryEconomy()
        e.update(10, charging = false) shouldBe true
        e.update(20, charging = false) shouldBe false
        e.update(5, charging = false) shouldBe true
        e.update(5, charging = true) shouldBe false
        e.update(5, charging = true) shouldBe false
    }

    "frame rate drops to 1 fps and restores the previous rate" {
        val e = BatteryEconomy()
        e.frameRate(normalFps = 2) shouldBe 2
        e.update(12, charging = false)
        e.frameRate(normalFps = 2) shouldBe 1
        e.update(21, charging = false)
        e.frameRate(normalFps = 2) shouldBe 2
        e.frameRate(normalFps = 3) shouldBe 3
    }
})
