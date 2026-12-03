package app.companion.core.speech

import app.companion.core.InMemoryAudioDeviceAnswers
import app.companion.core.gen.AUDIO_DEVICE_POOL
import app.companion.core.gen.deviceAnswers
import app.companion.core.gen.outputDevices
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.next

class AudioOutputClassifierTest : StringSpec({
    fun device(kind: OutputKind, i: Int = 0) =
        OutputDevice(kind, DeviceKey.of(kind.ordinal, "AA:BB:CC:DD:EE:%02X".format(i), "$kind-$i"), "$kind-$i")

    val headphones = device(OutputKind.WIRED_HEADPHONES)
    val speaker = device(OutputKind.BUILTIN_SPEAKER)
    val bt = device(OutputKind.BLUETOOTH_CLASSIC)
    val usb = device(OutputKind.USB_OTHER)

    "device key: SHA-256 of type|address|name, stable, lowercase hex, differs per part" {
        // SHA-256("8|AA|Buds") вычислен независимо от кода.
        DeviceKey.of(8, "AA", "Buds").sha256Hex shouldBe
            java.security.MessageDigest.getInstance("SHA-256").digest("8|AA|Buds".toByteArray())
                .joinToString("") { "%02x".format(it) }
        DeviceKey.of(8, "AA", "Buds") shouldBe DeviceKey.of(8, "AA", "Buds")
        DeviceKey.of(8, "AA", "Buds") shouldNotBe DeviceKey.of(26, "AA", "Buds")
        DeviceKey.of(8, "AA", "Buds") shouldNotBe DeviceKey.of(8, "AB", "Buds")
        DeviceKey.of(8, null, null) shouldBe DeviceKey.of(8, "", "")
        DeviceKey.of(8, "AA", "Buds").toString().contains("AA") shouldBe false
    }

    "classify: private by kind ignores answers, never-private kinds ignore PRIVATE answer" {
        val privateKinds = listOf(
            OutputKind.WIRED_HEADPHONES, OutputKind.WIRED_HEADSET, OutputKind.USB_HEADSET,
            OutputKind.BLE_HEADSET, OutputKind.HEARING_AID,
        )
        val neverKinds = listOf(
            OutputKind.BUILTIN_SPEAKER, OutputKind.BUILTIN_EARPIECE, OutputKind.BLE_SPEAKER,
            OutputKind.BLE_BROADCAST, OutputKind.OTHER,
        )
        for (k in privateKinds) {
            val d = device(k)
            AudioOutputClassifier.classify(d, emptyMap()) shouldBe DeviceClass.PRIVATE
            AudioOutputClassifier.classify(d, mapOf(d.key to DeviceAnswer.NOT_PRIVATE)) shouldBe DeviceClass.PRIVATE
        }
        for (k in neverKinds) {
            val d = device(k)
            AudioOutputClassifier.classify(d, emptyMap()) shouldBe DeviceClass.NOT_PRIVATE
            AudioOutputClassifier.classify(d, mapOf(d.key to DeviceAnswer.PRIVATE)) shouldBe DeviceClass.NOT_PRIVATE
        }
    }

    "classify: Bluetooth classic and other USB depend on the answer" {
        for (d in listOf(bt, usb)) {
            AudioOutputClassifier.classify(d, emptyMap()) shouldBe DeviceClass.NEEDS_ANSWER
            AudioOutputClassifier.classify(d, mapOf(d.key to DeviceAnswer.PRIVATE)) shouldBe DeviceClass.PRIVATE
            AudioOutputClassifier.classify(d, mapOf(d.key to DeviceAnswer.NOT_PRIVATE)) shouldBe DeviceClass.NOT_PRIVATE
        }
        // Ответ для другого устройства не применяется.
        val other = device(OutputKind.BLUETOOTH_CLASSIC, 1)
        AudioOutputClassifier.classify(bt, mapOf(other.key to DeviceAnswer.PRIVATE)) shouldBe DeviceClass.NEEDS_ANSWER
    }

    "route: empty route is not private" {
        AudioOutputClassifier.route(emptyList(), emptyMap()) shouldBe RouteState.NotPrivate(emptyList())
    }

    "route: speaker plus headphones is not private, in any order" {
        AudioOutputClassifier.route(listOf(headphones, speaker), emptyMap()) shouldBe RouteState.NotPrivate(emptyList())
        AudioOutputClassifier.route(listOf(speaker, headphones), emptyMap()) shouldBe RouteState.NotPrivate(emptyList())
        AudioOutputClassifier.route(listOf(headphones), emptyMap()) shouldBe RouteState.Private(listOf(headphones))
    }

    "route: Bluetooth without answer is not private and listed once in needsAnswer" {
        AudioOutputClassifier.route(listOf(bt), emptyMap()) shouldBe RouteState.NotPrivate(listOf(bt))
        AudioOutputClassifier.route(listOf(bt, headphones, bt), emptyMap()) shouldBe RouteState.NotPrivate(listOf(bt))
        AudioOutputClassifier.route(listOf(bt, headphones), mapOf(bt.key to DeviceAnswer.PRIVATE)) shouldBe
            RouteState.Private(listOf(bt, headphones))
    }

    "route: answer NOT_PRIVATE makes the route not private without a new question" {
        val answers = mapOf(bt.key to DeviceAnswer.NOT_PRIVATE)
        AudioOutputClassifier.route(listOf(bt), answers) shouldBe RouteState.NotPrivate(emptyList())
        AudioOutputClassifier.route(listOf(bt, usb), answers) shouldBe RouteState.NotPrivate(listOf(usb))
    }

    "routeFromConnected: empty or built-in outputs only are not private" {
        val earpiece = device(OutputKind.BUILTIN_EARPIECE)
        AudioOutputClassifier.routeFromConnected(emptyList(), emptyMap()) shouldBe RouteState.NotPrivate(emptyList())
        AudioOutputClassifier.routeFromConnected(listOf(speaker), emptyMap()) shouldBe RouteState.NotPrivate(emptyList())
        AudioOutputClassifier.routeFromConnected(listOf(speaker, earpiece), emptyMap()) shouldBe
            RouteState.NotPrivate(emptyList())
        AudioOutputClassifier.routeFromConnected(
            listOf(speaker, earpiece),
            mapOf(speaker.key to DeviceAnswer.PRIVATE, earpiece.key to DeviceAnswer.PRIVATE),
        ) shouldBe RouteState.NotPrivate(emptyList())
    }

    "routeFromConnected: headphones with built-in speaker are private, with external speaker are not" {
        val bleSpeaker = device(OutputKind.BLE_SPEAKER)
        val earpiece = device(OutputKind.BUILTIN_EARPIECE)
        AudioOutputClassifier.routeFromConnected(listOf(speaker, earpiece, headphones), emptyMap()) shouldBe
            RouteState.Private(listOf(headphones))
        AudioOutputClassifier.routeFromConnected(listOf(speaker, headphones, bleSpeaker), emptyMap()) shouldBe
            RouteState.NotPrivate(emptyList())
    }

    "routeFromConnected: headphones with unknown device require an answer and become private once answered PRIVATE" {
        AudioOutputClassifier.routeFromConnected(listOf(speaker, headphones, bt), emptyMap()) shouldBe
            RouteState.NotPrivate(listOf(bt))
        AudioOutputClassifier.routeFromConnected(
            listOf(speaker, headphones, bt, bt),
            emptyMap(),
        ) shouldBe RouteState.NotPrivate(listOf(bt))
        AudioOutputClassifier.routeFromConnected(
            listOf(speaker, headphones, bt),
            mapOf(bt.key to DeviceAnswer.PRIVATE),
        ) shouldBe RouteState.Private(listOf(headphones, bt))
        AudioOutputClassifier.routeFromConnected(
            listOf(speaker, headphones, bt),
            mapOf(bt.key to DeviceAnswer.NOT_PRIVATE),
        ) shouldBe RouteState.NotPrivate(emptyList())
    }

    "routeFromConnected: mixed external outputs require every external output to be private" {
        val bleHeadset = device(OutputKind.BLE_HEADSET)
        val other = device(OutputKind.OTHER)
        AudioOutputClassifier.routeFromConnected(listOf(speaker, headphones, bleHeadset), emptyMap()) shouldBe
            RouteState.Private(listOf(headphones, bleHeadset))
        AudioOutputClassifier.routeFromConnected(listOf(speaker, headphones, other), emptyMap()) shouldBe
            RouteState.NotPrivate(emptyList())
        AudioOutputClassifier.routeFromConnected(
            listOf(speaker, bt, usb),
            mapOf(bt.key to DeviceAnswer.PRIVATE),
        ) shouldBe RouteState.NotPrivate(listOf(usb))
    }

    "in-memory answers: set, overwrite and forget update the flow" {
        val store = InMemoryAudioDeviceAnswers()
        store.set(bt.key, bt.displayName, DeviceAnswer.PRIVATE)
        store.answers.value shouldBe mapOf(bt.key to DeviceAnswer.PRIVATE)
        AudioOutputClassifier.route(listOf(bt), store.answers.value) shouldBe RouteState.Private(listOf(bt))
        store.set(bt.key, bt.displayName, DeviceAnswer.NOT_PRIVATE)
        store.answers.value shouldBe mapOf(bt.key to DeviceAnswer.NOT_PRIVATE)
        store.forget(bt.key)
        store.answers.value shouldBe emptyMap()
        store.names.value shouldBe emptyMap()
    }

    "generators: pool covers all kinds, routes and answers are well formed" {
        AUDIO_DEVICE_POOL.map { it.kind }.toSet() shouldBe OutputKind.entries.toSet()
        val routes = List(300) { Arb.outputDevices().next() }
        routes.any { it.isEmpty() } shouldBe true
        routes.any { r -> r.size != r.map { it.key }.toSet().size } shouldBe true
        routes.flatten().map { it.kind }.toSet() shouldContainAll OutputKind.entries
        val answers = List(50) { Arb.deviceAnswers().next() }
        answers.all { m -> m.keys.all { k -> AUDIO_DEVICE_POOL.any { it.key == k } } } shouldBe true
    }
})
