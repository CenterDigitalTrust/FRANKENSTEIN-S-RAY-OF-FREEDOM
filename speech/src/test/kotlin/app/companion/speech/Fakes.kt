package app.companion.speech

/** Главный поток с ручными часами: [post] выполняется сразу, отложенные действия — по [advanceBy]. */
class FakeMainThread : MainThread {
    private var time = 0L
    private val delayed = mutableListOf<Pair<Long, () -> Unit>>()

    override fun post(action: () -> Unit) = action()

    override fun postDelayed(delayMs: Long, action: () -> Unit): Cancellable {
        val entry = (time + delayMs.coerceAtLeast(0)) to action
        delayed += entry
        return Cancellable { delayed.remove(entry) }
    }

    override fun now(): Long = time

    fun advanceBy(ms: Long) {
        val target = time + ms
        while (true) {
            val next = delayed.filter { it.first <= target }.minByOrNull { it.first } ?: break
            delayed.remove(next)
            time = next.first
            next.second()
        }
        time = target
    }
}

/** Распознаватель-заглушка: запоминает вызовы и последнего слушателя. */
class FakeRecognizer : Recognizer {
    var starts = 0
    var cancels = 0
    var destroyed = false
    var lastTag: String? = null
    var listener: RecognizerListener? = null

    override fun start(localeTag: String, listener: RecognizerListener) {
        starts++
        lastTag = localeTag
        this.listener = listener
    }

    override fun cancel() {
        cancels++
    }

    override fun destroy() {
        destroyed = true
    }
}

class FakeRecognizerFactory {
    val created = mutableListOf<FakeRecognizer>()
    val last: FakeRecognizer get() = created.last()
    val totalStarts: Int get() = created.sumOf { it.starts }
    fun create(): Recognizer = FakeRecognizer().also { created += it }
}
