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

/** Движок синтеза-заглушка: запоминает запросы речи; события подаются тестом. */
class FakeTtsEngine : TtsEngine {
    data class Spoken(val text: String, val id: String, val volume: Float, val rate: Float, val tag: String?)

    var listener: TtsListener? = null
    var onReady: ((Boolean) -> Unit)? = null
    val unavailableTags = mutableSetOf<String>()
    val spoken = mutableListOf<Spoken>()
    var stops = 0
    var shutdown = false
    private var tag: String? = null

    val lastId: String get() = spoken.last().id

    override fun init(listener: TtsListener, onReady: (Boolean) -> Unit) {
        this.listener = listener
        this.onReady = onReady
    }

    override fun setLanguage(localeTag: String): Boolean {
        tag = localeTag
        return localeTag !in unavailableTags
    }

    override fun speak(text: String, utteranceId: String, volume: Float, rate: Float): Boolean {
        spoken += Spoken(text, utteranceId, volume, rate, tag)
        return true
    }

    override fun stop() {
        stops++
    }

    override fun shutdown() {
        shutdown = true
    }

    fun ready(ok: Boolean = true) = onReady!!(ok)
    fun started() = listener!!.onStart(lastId)
    fun range(start: Int) = listener!!.onRangeStart(lastId, start)
    fun done() = listener!!.onDone(lastId)
    fun error() = listener!!.onError(lastId)
}

class FakeAudioFocus : AudioFocus {
    var result = FocusRequestResult.GRANTED
    var requests = 0
    var abandons = 0
    private var onChange: ((FocusChange) -> Unit)? = null

    override fun request(onChange: (FocusChange) -> Unit): FocusRequestResult {
        requests++
        this.onChange = onChange
        return result
    }

    override fun abandon() {
        abandons++
    }

    fun change(change: FocusChange) = onChange!!(change)
}

/** Уведомления-замены речи с отметкой времени по ручным часам. */
class FakeFallbackNotifier(private val main: FakeMainThread) : PromptFallbackNotifier {
    val shown = mutableListOf<Pair<String, Long>>()

    override fun show(text: String, language: app.companion.core.model.Language): Boolean {
        shown += text to main.now()
        return true
    }
}

class FakeAudioRouteSource : AudioRouteSource {
    var headphones = false
    var call = false
    var listener: AudioRouteSource.Listener? = null

    override fun headphonesConnected() = headphones
    override fun inCall() = call
    override fun start(listener: AudioRouteSource.Listener) {
        this.listener = listener
    }

    override fun stop() {
        listener = null
    }
}
