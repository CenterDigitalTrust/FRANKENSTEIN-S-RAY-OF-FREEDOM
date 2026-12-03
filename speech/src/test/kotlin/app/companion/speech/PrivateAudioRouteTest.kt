package app.companion.speech

import android.media.AudioDeviceInfo
import app.companion.core.InMemoryAudioDeviceAnswers
import app.companion.core.model.Language
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.core.speech.OutputKind
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.RouteState
import app.companion.core.speech.SpeakResult
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val WIRED = outputDevice(OutputKind.WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "Wired")
private val BUDS = outputDevice(OutputKind.BLUETOOTH_CLASSIC, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Buds", "AA:BB")
private val USB_STICK = outputDevice(OutputKind.USB_OTHER, AudioDeviceInfo.TYPE_USB_DEVICE, "USB")

/** Маршрут с фейковым источником; [losses] и [questions] — вызовы колбэков. */
private class RouteHarness(scope: CoroutineScope, initial: Map<DeviceKey, DeviceAnswer> = emptyMap()) {
    val main = FakeMainThread()
    val source = FakeAudioRouteSource()
    val answers = InMemoryAudioDeviceAnswers(initial)
    var losses = 0
    val questions = mutableListOf<OutputDevice>()
    var onLost: () -> Unit = {}
    val route = PrivateAudioRoute(source, answers, main, scope, { losses++; onLost() }, { questions += it })
}

@OptIn(ExperimentalCoroutinesApi::class)
class PrivateAudioRouteTest : StringSpec({

    "headphones unplugged during a prompt stop it at once and it never moves to the speaker" {
        runTest {
            val h = RouteHarness(backgroundScope)
            val engine = FakeTtsEngine()
            val focus = FakeAudioFocus()
            val voice = TtsVoiceOutput(engine, focus, { VoiceParams(100, 1f) }, { h.route.current() }, h.main)
            h.onLost = { voice.onPrivateRouteLost() }
            h.source.connected = listOf(h.source.speaker, WIRED)
            h.source.route = listOf(WIRED)
            h.route.start()
            runCurrent()
            h.route.state.value.shouldBeInstanceOf<RouteState.Private>()
            engine.ready()

            val result = async { voice.speak("Похоже, стоит сделать паузу.", Language.UK, OutputRoute.PRIVATE_ONLY) }
            runCurrent()
            engine.started()
            // ACTION_AUDIO_BECOMING_NOISY приходит до переключения звука на динамик.
            h.source.listener!!.onBecomingNoisy()
            h.source.unplug(WIRED)
            runCurrent()

            result.await() shouldBe SpeakResult.RouteLost
            engine.stops shouldBe 1
            // Сигнал noisy и последующее отключение сообщают о потере каждый; повтор безвреден.
            (h.losses >= 1) shouldBe true
            h.route.state.value shouldBe RouteState.NotPrivate(emptyList())
            focus.change(FocusChange.GAIN)
            engine.spoken shouldHaveSize 1
        }
    }

    "a route device removed without noisy broadcast still ends the prompt" {
        runTest {
            val h = RouteHarness(backgroundScope)
            val engine = FakeTtsEngine()
            val voice = TtsVoiceOutput(engine, FakeAudioFocus(), { VoiceParams(100, 1f) }, { h.route.current() }, h.main)
            h.onLost = { voice.onPrivateRouteLost() }
            h.route.start()
            h.source.plug(WIRED)
            engine.ready()

            val result = async { voice.speak("Похоже, стоит сделать паузу.", Language.UK, OutputRoute.PRIVATE_ONLY) }
            runCurrent()
            engine.started()
            h.source.unplug(WIRED)
            runCurrent()

            result.await() shouldBe SpeakResult.RouteLost
            h.losses shouldBe 1
        }
    }

    "a prompt does not start when the actual route is the speaker although headphones are connected" {
        runTest {
            val h = RouteHarness(backgroundScope)
            val engine = FakeTtsEngine()
            val voice = TtsVoiceOutput(engine, FakeAudioFocus(), { VoiceParams(100, 1f) }, { h.route.current() }, h.main)
            h.route.start()
            h.source.plug(WIRED)
            engine.ready()
            // Android переключил речь на колонку без события устройств: проверка перед Подсказкой это видит.
            h.source.route = listOf(h.source.speaker)

            val result = async { voice.speak("Похоже, стоит сделать паузу.", Language.UK, OutputRoute.PRIVATE_ONLY) }
            runCurrent()

            result.await() shouldBe SpeakResult.RouteLost
            engine.spoken.shouldBeEmpty()
        }
    }

    "only a Private to NotPrivate transition or loss of a route device counts as a loss" {
        runTest {
            val h = RouteHarness(backgroundScope)
            h.route.start()
            h.source.listener!!.onDevicesAdded()
            h.losses shouldBe 0

            h.source.plug(WIRED)
            h.losses shouldBe 0
            h.route.state.value shouldBe RouteState.Private(listOf(WIRED))

            // Отключение устройства вне маршрута не прерывает речь в наушники.
            h.source.connected = h.source.connected + USB_STICK
            h.source.listener!!.onDevicesAdded()
            h.source.connected = h.source.connected - USB_STICK
            h.source.listener!!.onDevicesRemoved(listOf(USB_STICK))
            h.losses shouldBe 0

            h.source.unplug(WIRED)
            h.losses shouldBe 1
            h.source.listener!!.onDevicesAdded()
            h.losses shouldBe 1
        }
    }

    "an unknown device is asked about once per connection and stays not private until answered" {
        runTest {
            val h = RouteHarness(backgroundScope)
            h.route.start()
            runCurrent()

            h.source.plug(BUDS)
            h.source.listener!!.onDevicesAdded()
            h.route.current()
            h.questions shouldContainExactly listOf(BUDS)
            h.route.state.value shouldBe RouteState.NotPrivate(listOf(BUDS))

            // Вопрос закрыт без ответа: повтор только при следующем подключении.
            h.source.unplug(BUDS)
            h.source.plug(BUDS)
            h.questions shouldContainExactly listOf(BUDS, BUDS)

            h.answers.set(BUDS.key, BUDS.displayName, DeviceAnswer.PRIVATE)
            runCurrent()
            h.route.state.value shouldBe RouteState.Private(listOf(BUDS))
            h.questions shouldHaveSize 2
        }
    }

    "a device answered earlier is not asked about and follows the answer" {
        runTest {
            val h = RouteHarness(backgroundScope, mapOf(USB_STICK.key to DeviceAnswer.NOT_PRIVATE))
            h.route.start()
            runCurrent()
            h.source.plug(USB_STICK)
            h.questions.shouldBeEmpty()
            h.route.state.value shouldBe RouteState.NotPrivate(emptyList())

            h.answers.set(USB_STICK.key, USB_STICK.displayName, DeviceAnswer.PRIVATE)
            runCurrent()
            h.route.state.value shouldBe RouteState.Private(listOf(USB_STICK))

            // «Колонка или другое» в настройках во время речи — потеря приватного маршрута.
            h.answers.set(USB_STICK.key, USB_STICK.displayName, DeviceAnswer.NOT_PRIVATE)
            runCurrent()
            h.route.state.value shouldBe RouteState.NotPrivate(emptyList())
            h.losses shouldBe 1
            h.questions.shouldBeEmpty()
        }
    }

    "call mode is tracked and no callbacks come after stop" {
        runTest {
            val h = RouteHarness(backgroundScope)
            h.route.start()
            h.route.inCall.value shouldBe false
            h.source.call = true
            h.source.listener!!.onModeChanged()
            h.route.inCall.value shouldBe true

            h.source.plug(WIRED)
            val listener = h.source.listener!!
            h.route.stop()
            h.source.listener shouldBe null
            h.source.route = listOf(BUDS)
            listener.onDevicesAdded()
            listener.onBecomingNoisy()
            h.route.current() shouldBe RouteState.NotPrivate(listOf(BUDS))
            h.losses shouldBe 0
            h.questions.shouldBeEmpty()
        }
    }

    "AudioDeviceInfo types map to output kinds" {
        val expected = mapOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES to OutputKind.WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET to OutputKind.WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET to OutputKind.USB_HEADSET,
            AudioDeviceInfo.TYPE_BLE_HEADSET to OutputKind.BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID to OutputKind.HEARING_AID,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to OutputKind.BLUETOOTH_CLASSIC,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO to OutputKind.BLUETOOTH_CLASSIC,
            AudioDeviceInfo.TYPE_USB_DEVICE to OutputKind.USB_OTHER,
            AudioDeviceInfo.TYPE_USB_ACCESSORY to OutputKind.USB_OTHER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to OutputKind.BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE to OutputKind.BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE to OutputKind.BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_BLE_SPEAKER to OutputKind.BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST to OutputKind.BLE_BROADCAST,
            AudioDeviceInfo.TYPE_HDMI to OutputKind.OTHER,
            AudioDeviceInfo.TYPE_LINE_ANALOG to OutputKind.OTHER,
            AudioDeviceInfo.TYPE_AUX_LINE to OutputKind.OTHER,
            AudioDeviceInfo.TYPE_DOCK to OutputKind.OTHER,
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX to OutputKind.OTHER,
            AudioDeviceInfo.TYPE_UNKNOWN to OutputKind.OTHER,
            9_999 to OutputKind.OTHER,
        )
        expected.forEach { (type, kind) -> AudioDeviceKinds.kind(type) shouldBe kind }
    }

    "below API 33 PrivateAudioRoute uses connected outputs with AudioOutputClassifier.routeFromConnected" {
        runTest {
            val h = RouteHarness(backgroundScope)
            h.source.actualRouteSupported = false
            h.source.connected = listOf(h.source.speaker, WIRED)
            h.source.route = listOf(h.source.speaker) // игнорируется при supportsActualRoute = false
            h.route.start()
            runCurrent()

            h.route.state.value shouldBe RouteState.Private(listOf(WIRED))

            // Подключение неизвестного Bluetooth-устройства прерывает приватность и задаёт вопрос.
            h.source.connected = listOf(h.source.speaker, WIRED, BUDS)
            h.source.listener!!.onDevicesAdded()
            runCurrent()
            h.losses shouldBe 1
            h.route.state.value shouldBe RouteState.NotPrivate(listOf(BUDS))
            h.questions shouldContainExactly listOf(BUDS)

            // Ответ PRIVATE возвращает приватный маршрут с обоими внешними устройствами.
            h.answers.set(BUDS.key, BUDS.displayName, DeviceAnswer.PRIVATE)
            runCurrent()
            h.route.state.value shouldBe RouteState.Private(listOf(WIRED, BUDS))
        }
    }
})
