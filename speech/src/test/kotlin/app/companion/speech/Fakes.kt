package app.companion.speech

import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.core.speech.OutputKind
import app.companion.core.speech.RouteState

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
    var inits = 0
    var shutdown = false
    private var tag: String? = null

    val lastId: String get() = spoken.last().id

    override fun init(listener: TtsListener, onReady: (Boolean) -> Unit) {
        inits++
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

/** Маршрут через проводные наушники. */
val PRIVATE_ROUTE: RouteState = RouteState.Private(
    listOf(OutputDevice(OutputKind.WIRED_HEADPHONES, DeviceKey.of(3, null, "Wired"), "Wired")),
)

/** Маршрут через встроенный динамик. */
val SPEAKER_ROUTE: RouteState = RouteState.NotPrivate(emptyList())

/** Устройство вывода с ключом из типа, адреса и имени, как у `AndroidAudioRouteSource`. */
fun outputDevice(kind: OutputKind, type: Int, name: String, address: String? = null) =
    OutputDevice(kind, DeviceKey.of(type, address, name), name)

/**
 * Источник устройств-заглушка: [connected] — подключённые выводы, [route] — фактический маршрут речи
 * (по умолчанию динамик). [plug] и [unplug] меняют оба списка и вызывают колбэки, как `AudioDeviceCallback`.
 */
class FakeAudioRouteSource : AudioRouteSource {
    val speaker = outputDevice(OutputKind.BUILTIN_SPEAKER, 2, "Phone speaker")
    var connected: List<OutputDevice> = listOf(speaker)
    var route: List<OutputDevice> = listOf(speaker)
    var call = false
    var listener: AudioRouteSource.Listener? = null

    override fun connectedOutputs() = connected
    override fun routeDevices() = route
    override fun inCall() = call
    override fun start(listener: AudioRouteSource.Listener) {
        this.listener = listener
    }

    override fun stop() {
        listener = null
    }

    /** Подключает [device], и Android направляет речь в него. */
    fun plug(device: OutputDevice) {
        connected = connected + device
        route = listOf(device)
        listener?.onDevicesAdded()
    }

    /** Отключает [device]; маршрут возвращается на динамик. */
    fun unplug(device: OutputDevice) {
        connected = connected - device
        route = listOf(speaker)
        listener?.onDevicesRemoved(listOf(device))
    }
}
