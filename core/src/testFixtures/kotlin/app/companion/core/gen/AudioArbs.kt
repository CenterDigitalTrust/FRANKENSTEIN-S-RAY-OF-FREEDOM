package app.companion.core.gen

import app.companion.core.SpeakScript
import app.companion.core.language
import app.companion.core.model.Language
import app.companion.core.speech.AudioOutputClassifier
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.core.speech.OutputKind
import app.companion.core.speech.RouteState
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.pair

/** Малый пул устройств: по 3 на каждый [OutputKind], чтобы ключи в маршрутах и ответах совпадали и повторялись. */
val AUDIO_DEVICE_POOL: List<OutputDevice> = OutputKind.entries.flatMap { kind ->
    (0 until 3).map { i ->
        val name = "${kind.name.lowercase()}-$i"
        OutputDevice(kind, DeviceKey.of(kind.ordinal, "00:11:22:33:44:%02X".format(i), name), name)
    }
}

/**
 * Маршрут вывода: пустой, одно устройство, произвольный набор из пула (все [OutputKind]),
 * смешанный «приватное + неприватное» и маршрут с повтором одного устройства.
 */
fun Arb.Companion.outputDevices(): Arb<List<OutputDevice>> {
    val device = Arb.element(AUDIO_DEVICE_POOL)
    val ofKind = { kinds: Set<OutputKind> -> Arb.element(AUDIO_DEVICE_POOL.filter { it.kind in kinds }) }
    val privateByKind = ofKind(
        setOf(
            OutputKind.WIRED_HEADPHONES, OutputKind.WIRED_HEADSET, OutputKind.USB_HEADSET,
            OutputKind.BLE_HEADSET, OutputKind.HEARING_AID,
        ),
    )
    return Arb.choice(
        Arb.constant(emptyList()),
        device.map { listOf(it) },
        Arb.list(device, 0..6),
        arbitrary {
            val pair = listOf(privateByKind.bind(), device.bind())
            if (Arb.boolean().bind()) pair else pair.reversed()
        },
        arbitrary {
            val d = device.bind()
            val rest = Arb.list(device, 0..2).bind()
            if (Arb.boolean().bind()) listOf(d) + rest + d else listOf(d, d) + rest
        },
        Arb.enum<OutputKind>().map { k -> AUDIO_DEVICE_POOL.filter { it.kind == k } },
    )
}

/**
 * Входы и исходы одной доставки дневной Подсказки (Property 70): маршрут, громкость, готовность TTS,
 * исход речи фейкового `VoiceOutput`, длительность «звука», согласие публикации тихого уведомления, текст и язык.
 */
data class DeliveryOutcome(
    val route: RouteState,
    val volumePercent: Int,
    val readiness: TtsReadiness,
    val speak: SpeakScript,
    val notificationAccepted: Boolean,
    val text: String,
    val language: Language,
)

private val DELIVERY_TEXTS = listOf(
    "Похоже, сейчас непросто. Сделай паузу.",
    "Схоже, зараз непросто. Зроби паузу й подзвони м'якому другу.",
    "It seems hard right now. Take a pause, it's OK.",
    "Возможно, стоит ОТОЙТИ в сторону. Позвоните куратору!",
    "Можливо, варто вийти на свіже повітря? Подзвоніть куратору.",
)

/**
 * [DeliveryOutcome]: маршрут из [outputDevices] и [deviceAnswers] через [AudioOutputClassifier.route]
 * (приватный примерно в половине случаев), громкость 0..100 с границами 0, 1, 100, все [TtsReadiness]
 * и [SpeakResult], ошибка до начала речи (`speechMs = 0`) и во время речи, отказ публикации около 1 из 5.
 */
fun Arb.Companion.deliveryOutcomes(): Arb<DeliveryOutcome> {
    val privateRoute: Arb<RouteState> = Arb.list(
        Arb.element(AUDIO_DEVICE_POOL.filter { it.kind in AUDIO_PRIVATE_BY_KIND }), 1..3,
    ).map { RouteState.Private(it) }
    val anyRoute: Arb<RouteState> = arbitrary {
        AudioOutputClassifier.route(Arb.outputDevices().bind(), Arb.deviceAnswers().bind())
    }
    val speakResults = listOf(SpeakResult.Completed, SpeakResult.RouteLost, SpeakResult.Failed, SpeakResult.NotStarted)
    return arbitrary {
        val result = Arb.element(speakResults).bind()
        val speechMs = when (result) {
            SpeakResult.NotStarted -> 0L
            SpeakResult.Completed -> Arb.long(1L..8_000L).bind()
            else -> Arb.choice(Arb.constant(0L), Arb.long(1L..8_000L)).bind()
        }
        DeliveryOutcome(
            route = Arb.choice(privateRoute, anyRoute).bind(),
            volumePercent = Arb.choice(Arb.element(0, 1, 100), Arb.int(0..100)).bind(),
            readiness = Arb.enum<TtsReadiness>().bind(),
            speak = SpeakScript(result, speechMs),
            notificationAccepted = Arb.int(0..4).bind() != 0,
            text = Arb.element(DELIVERY_TEXTS).bind(),
            language = Arb.language().bind(),
        )
    }
}

private val AUDIO_PRIVATE_BY_KIND = setOf(
    OutputKind.WIRED_HEADPHONES, OutputKind.WIRED_HEADSET, OutputKind.USB_HEADSET,
    OutputKind.BLE_HEADSET, OutputKind.HEARING_AID,
)

/** Ответы Пользователя по ключам из [AUDIO_DEVICE_POOL], включая ответы для устройств любого вида и пустую карту. */
fun Arb.Companion.deviceAnswers(): Arb<Map<DeviceKey, DeviceAnswer>> =
    Arb.list(Arb.pair(Arb.element(AUDIO_DEVICE_POOL).map { it.key }, Arb.enum<DeviceAnswer>()), 0..20)
        .map { it.toMap() }
