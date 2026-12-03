package app.companion.core.speech

import java.security.MessageDigest

/**
 * Вид устройства вывода, сведённый из констант `AudioDeviceInfo` (решение О10, конфликт 8).
 * Класс Bluetooth не читается: `BLUETOOTH_CONNECT` нет в перечне 2.5.
 */
enum class OutputKind {
    // Приватные по типу.
    WIRED_HEADPHONES, WIRED_HEADSET, USB_HEADSET, BLE_HEADSET, HEARING_AID,

    // Нужен ответ Пользователя «Это наушники или очки?».
    BLUETOOTH_CLASSIC, USB_OTHER,

    // Не приватные по типу.
    BUILTIN_SPEAKER, BUILTIN_EARPIECE, BLE_SPEAKER, BLE_BROADCAST, OTHER,
}

/** Ключ устройства: SHA-256 строки «тип|адрес|имя» в нижнем hex. Адрес и имя из ключа не восстанавливаются. */
@JvmInline
value class DeviceKey(val sha256Hex: String) {
    init {
        require(sha256Hex.length == 64 && sha256Hex.all { it in '0'..'9' || it in 'a'..'f' }) {
            "DeviceKey must be 64 lowercase hex chars"
        }
    }

    override fun toString(): String = "DeviceKey(${sha256Hex.take(8)}…)"

    companion object {
        /** Ключ из `getType()`, `getAddress()` и `getProductName()`; `null` даёт пустую часть строки. */
        fun of(type: Int, address: String?, name: String?): DeviceKey {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$type|${address.orEmpty()}|${name.orEmpty()}".toByteArray(Charsets.UTF_8))
            return DeviceKey(digest.joinToString("") { "%02x".format(it.toInt() and 0xff) })
        }
    }
}

/** Устройство маршрута вывода. [displayName] — только для показа Пользователю. */
data class OutputDevice(val kind: OutputKind, val key: DeviceKey, val displayName: String)

/** Ответ Пользователя на вопрос «Это наушники или очки?». */
enum class DeviceAnswer { PRIVATE, NOT_PRIVATE }

/** Итог классификации одного устройства. */
enum class DeviceClass { PRIVATE, NOT_PRIVATE, NEEDS_ANSWER }

/** Состояние фактического маршрута вывода речи. */
sealed interface RouteState {
    data class Private(val devices: List<OutputDevice>) : RouteState

    /** [needsAnswer] — устройства маршрута без ответа Пользователя, без повторов по ключу. */
    data class NotPrivate(val needsAnswer: List<OutputDevice>) : RouteState
}

/** Классификация Приватного_аудиовывода (8.3, решение О10). */
object AudioOutputClassifier {
    private val PRIVATE_BY_KIND = setOf(
        OutputKind.WIRED_HEADPHONES,
        OutputKind.WIRED_HEADSET,
        OutputKind.USB_HEADSET,
        OutputKind.BLE_HEADSET,
        OutputKind.HEARING_AID,
    )
    private val NEEDS_ANSWER_KINDS = setOf(OutputKind.BLUETOOTH_CLASSIC, OutputKind.USB_OTHER)
    private val BUILTIN_KINDS = setOf(OutputKind.BUILTIN_SPEAKER, OutputKind.BUILTIN_EARPIECE)

    /**
     * Приватные по типу устройства — [DeviceClass.PRIVATE] без учёта ответа; Bluetooth classic и прочие USB —
     * по ответу, без ответа [DeviceClass.NEEDS_ANSWER]; остальные виды никогда не приватны, ответ игнорируется.
     */
    fun classify(device: OutputDevice, answers: Map<DeviceKey, DeviceAnswer>): DeviceClass = when (device.kind) {
        in PRIVATE_BY_KIND -> DeviceClass.PRIVATE
        in NEEDS_ANSWER_KINDS -> when (answers[device.key]) {
            DeviceAnswer.PRIVATE -> DeviceClass.PRIVATE
            DeviceAnswer.NOT_PRIVATE -> DeviceClass.NOT_PRIVATE
            null -> DeviceClass.NEEDS_ANSWER
        }
        else -> DeviceClass.NOT_PRIVATE
    }

    /** Private ⇔ список маршрута не пуст и каждое устройство классифицировано PRIVATE (8.3). */
    fun route(routeDevices: List<OutputDevice>, answers: Map<DeviceKey, DeviceAnswer>): RouteState {
        val classes = routeDevices.map { classify(it, answers) }
        if (routeDevices.isNotEmpty() && classes.all { it == DeviceClass.PRIVATE }) {
            return RouteState.Private(routeDevices)
        }
        val needsAnswer = routeDevices.filterIndexed { i, _ -> classes[i] == DeviceClass.NEEDS_ANSWER }
            .distinctBy { it.key }
        return RouteState.NotPrivate(needsAnswer)
    }

    /**
     * API 30–32: фактический маршрут недоступен. Private ⇔ среди подключённых выходов есть хотя бы один
     * [DeviceClass.PRIVATE] и ни один другой внешний выход (любой, кроме встроенного динамика и слухового
     * динамика телефона) не является [DeviceClass.NOT_PRIVATE] или [DeviceClass.NEEDS_ANSWER]. Встроенный динамик
     * и слуховой динамик телефона игнорируются и приватными не бывают (8.3, Д14).
     */
    fun routeFromConnected(connectedOutputs: List<OutputDevice>, answers: Map<DeviceKey, DeviceAnswer>): RouteState {
        val external = connectedOutputs.filter { it.kind !in BUILTIN_KINDS }
        val classes = external.map { classify(it, answers) }
        if (external.isNotEmpty() && classes.all { it == DeviceClass.PRIVATE }) {
            return RouteState.Private(external)
        }
        val needsAnswer = external.filterIndexed { i, _ -> classes[i] == DeviceClass.NEEDS_ANSWER }
            .distinctBy { it.key }
        return RouteState.NotPrivate(needsAnswer)
    }
}
