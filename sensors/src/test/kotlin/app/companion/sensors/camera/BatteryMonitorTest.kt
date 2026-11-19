package app.companion.sensors.camera

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private class FakeBatterySource(private val initial: BatteryState?) : BatterySource {
    var listener: ((BatteryState) -> Unit)? = null

    override fun register(onChange: (BatteryState) -> Unit): BatteryState? {
        listener = onChange
        return initial
    }

    override fun unregister() { listener = null }

    fun send(level: Int, charging: Boolean = false) = listener?.invoke(BatteryState(level, charging))
}

class BatteryMonitorTest : FunSpec({

    test("гистерезис: ниже 15 % экономия, 15–19 % без изменений, 20 % выход (5.6)") {
        val source = FakeBatterySource(BatteryState(50, false))
        val monitor = BatteryMonitor(source).apply { start() }
        monitor.economy.value shouldBe false
        monitor.frameRate.value shouldBe 2

        source.send(14)
        monitor.economy.value shouldBe true
        monitor.frameRate.value shouldBe 1

        source.send(19)
        monitor.economy.value shouldBe true

        source.send(20)
        monitor.economy.value shouldBe false
        monitor.frameRate.value shouldBe 2
    }

    test("зарядка выключает экономию") {
        val source = FakeBatterySource(BatteryState(10, false))
        val monitor = BatteryMonitor(source).apply { start() }
        monitor.economy.value shouldBe true

        source.send(10, charging = true)
        monitor.economy.value shouldBe false
        monitor.frameRate.value shouldBe 2
    }

    test("экономия меняет частоту прореживания камеры") {
        val source = FakeBatterySource(BatteryState(80, false))
        val monitor = BatteryMonitor(source).apply { start() }
        val camera = FakeCameraRig()
        camera.core.setFrameRate(monitor.frameRate.value)
        camera.core.frameRate shouldBe 2

        source.send(12)
        camera.core.setFrameRate(monitor.frameRate.value)
        camera.core.frameRate shouldBe 1
    }

    test("после stop события не учитываются") {
        val source = FakeBatterySource(BatteryState(50, false))
        val monitor = BatteryMonitor(source).apply { start() }
        val listener = source.listener!!
        monitor.stop()

        source.listener.shouldBeNull()
        listener(BatteryState(5, false))
        monitor.economy.value shouldBe false
    }

    test("данные ACTION_BATTERY_CHANGED переводятся в проценты и зарядку") {
        batteryStateOf(level = 7, scale = 50, status = 3, plugged = 0) shouldBe BatteryState(14, false)
        batteryStateOf(level = 40, scale = 100, status = 2, plugged = 0) shouldBe BatteryState(40, true)
        batteryStateOf(level = 40, scale = 100, status = 3, plugged = 1) shouldBe BatteryState(40, true)
        batteryStateOf(level = -1, scale = 100, status = 3, plugged = 0).shouldBeNull()
    }
})
