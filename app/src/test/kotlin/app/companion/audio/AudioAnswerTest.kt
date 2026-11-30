package app.companion.audio

import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

private val KEY = DeviceKey.of(type = 8, address = "00:11:22:33:44:55", name = "Buds")

class AudioAnswerTest : FunSpec({
    test("a well-formed answer from the notification button is parsed") {
        AudioAnswer.parse(AudioAnswer.ACTION, KEY.sha256Hex, "Buds", "PRIVATE") shouldBe
            AudioAnswer(KEY, "Buds", DeviceAnswer.PRIVATE)
        AudioAnswer.parse(AudioAnswer.ACTION, KEY.sha256Hex, null, "NOT_PRIVATE") shouldBe
            AudioAnswer(KEY, "", DeviceAnswer.NOT_PRIVATE)
    }

    test("foreign actions, damaged keys and unknown answers save nothing") {
        AudioAnswer.parse("other.action", KEY.sha256Hex, "Buds", "PRIVATE") shouldBe null
        AudioAnswer.parse(AudioAnswer.ACTION, "not-a-key", "Buds", "PRIVATE") shouldBe null
        AudioAnswer.parse(AudioAnswer.ACTION, null, "Buds", "PRIVATE") shouldBe null
        AudioAnswer.parse(AudioAnswer.ACTION, KEY.sha256Hex, "Buds", "MAYBE") shouldBe null
    }

    test("each answer button of a device gets its own request code") {
        AudioAnswer.requestCode(KEY, DeviceAnswer.PRIVATE) shouldNotBe AudioAnswer.requestCode(KEY, DeviceAnswer.NOT_PRIVATE)
    }
})
