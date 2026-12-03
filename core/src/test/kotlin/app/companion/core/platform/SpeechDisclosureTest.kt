package app.companion.core.platform

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class SpeechDisclosureTest : StringSpec({
    "requiresCloudDisclosure is true below API 33 and false on API 33+" {
        SpeechDisclosure.requiresCloudDisclosure(30) shouldBe true
        SpeechDisclosure.requiresCloudDisclosure(31) shouldBe true
        SpeechDisclosure.requiresCloudDisclosure(32) shouldBe true
        SpeechDisclosure.requiresCloudDisclosure(33) shouldBe false
        SpeechDisclosure.requiresCloudDisclosure(34) shouldBe false
        SpeechDisclosure.requiresCloudDisclosure(35) shouldBe false
    }
})
