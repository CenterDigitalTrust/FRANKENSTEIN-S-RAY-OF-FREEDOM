package app.companion.audio

import app.companion.speech.LockWatch
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/** Монитор блокировки, который считает регистрации, как `LockStateMonitor`: повторный start заменяет обработчик. */
private class CountingMonitor : LockWatch {
    var running = false
    var listener: ((Boolean) -> Unit)? = null
    override fun lockedNow(): Boolean = false
    override fun start(onChange: (locked: Boolean) -> Unit) {
        listener = onChange
        running = true
    }
    override fun stop() {
        listener = null
        running = false
    }
    fun emit(locked: Boolean) = listener?.invoke(locked)
}

class SharedLockWatchTest : FunSpec({
    test("session hold keeps the monitor running after prompt notifications stop (8.14)") {
        val monitor = CountingMonitor()
        val watch = SharedLockWatch(monitor)
        watch.hold()
        val seen = mutableListOf<Boolean>()
        watch.start { seen += it }
        watch.stop()
        monitor.running shouldBe true
        monitor.emit(true)
        seen.shouldContainExactly()
        watch.release()
        monitor.running shouldBe false
    }

    test("prompt notifications keep the monitor after the session ends and still get changes") {
        val monitor = CountingMonitor()
        val watch = SharedLockWatch(monitor)
        val seen = mutableListOf<Boolean>()
        watch.start { seen += it }
        watch.hold()
        watch.release()
        monitor.running shouldBe true
        monitor.emit(true)
        monitor.emit(false)
        seen.shouldContainExactly(true, false)
        watch.stop()
        monitor.running shouldBe false
    }

    test("the session does not replace the notifier callback") {
        val monitor = CountingMonitor()
        val watch = SharedLockWatch(monitor)
        val seen = mutableListOf<Boolean>()
        watch.start { seen += it }
        watch.hold()
        monitor.emit(true)
        seen.shouldContainExactly(true)
    }
})
