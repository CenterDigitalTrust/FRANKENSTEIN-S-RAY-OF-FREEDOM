package app.companion.core.gen

import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.core.speech.OutputKind
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.list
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

/** Ответы Пользователя по ключам из [AUDIO_DEVICE_POOL], включая ответы для устройств любого вида и пустую карту. */
fun Arb.Companion.deviceAnswers(): Arb<Map<DeviceKey, DeviceAnswer>> =
    Arb.list(Arb.pair(Arb.element(AUDIO_DEVICE_POOL).map { it.key }, Arb.enum<DeviceAnswer>()), 0..20)
        .map { it.toMap() }
