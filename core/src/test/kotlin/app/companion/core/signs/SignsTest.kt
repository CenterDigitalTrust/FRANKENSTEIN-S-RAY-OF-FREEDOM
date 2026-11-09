package app.companion.core.signs

import app.companion.core.FakeClock
import app.companion.core.lang.realPacks
import app.companion.core.model.Language
import app.companion.core.model.SignId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.nulls.shouldBeNull
import java.io.File

internal fun realSignConfig(): SignDetectorConfig {
    val dir = File(System.getProperty("companion.configDir") ?: "../config")
    return SignDetectorConfig.parse(File(dir, "sign-detectors.json").readText(Charsets.UTF_8))
}

private fun ids(vararg v: String) = v.map { SignId(it) }.toSet()

class SignsTest : StringSpec({
    "real config/sign-detectors.json loads" {
        val config = realSignConfig()
        config.keywordSigns.map { it.sign } shouldContain DangerSignalDetector.DANGER_SIGNAL
        config.loudness shouldBe LoudnessConfig(SignId("loud_voices"), 8.0f, 3000)
        config.imageLabelSigns.map { it.sign } shouldContain SignId("bar_nearby")
        config.keywordSigns.forEach { k -> k.phrases.keys shouldBe setOf(Language.UK, Language.RU, Language.EN) }
    }

    "invalid config is rejected" {
        shouldThrow<SignDetectorConfigException> { SignDetectorConfig.parse("{ nope") }
        shouldThrow<SignDetectorConfigException> {
            SignDetectorConfig.parse(
                """{"imageLabelSigns":[{"sign":"x","mlKitLabels":["Bar"],"minConfidence":1.5}],
                   "loudness":{"sign":"loud_voices","thresholdDb":8,"minDurationMs":3000}}""",
            )
        }
    }

    "keyword source matches token sequences and returns only sign ids" {
        val source = KeywordSignSource(realSignConfig())
        source.detect("Ну что, давай выпьем по пиву?", Language.RU) shouldBe ids("drink_offer")
        source.detect("Hey, long time no see! Let's hang out", Language.EN) shouldBe ids("hangout_invite", "old_acquaintances")
        source.detect("Добрый день, как дела на работе", Language.RU).shouldBeEmpty()
        // «травами» не совпадает с «трава»: сравниваются токены, а не подстроки.
        source.detect("лечусь травами", Language.RU).shouldBeEmpty()
        source.detect("давай выпьем", Language("xx")).shouldBeEmpty()
    }

    "image labels map by label and confidence" {
        val mapper = ImageLabelMapper(realSignConfig())
        mapper.map(listOf("Bar" to 0.75f, "Knife" to 0.79f)) shouldBe ids("bar_nearby")
        mapper.map(listOf("knife" to 0.8f, "Police" to 0.95f)) shouldBe ids("police_stop", "weapon_nearby")
        mapper.map(listOf("Tree" to 0.99f)).shouldBeEmpty()
    }

    "loudness sign appears after threshold holds for minDurationMs" {
        val clock = FakeClock()
        val analyzer = LoudnessAnalyzer(LoudnessConfig(SignId("loud_voices"), 8f, 3000), clock)
        analyzer.onRms(9f).shouldBeNull()
        clock.advanceSeconds(2)
        analyzer.onRms(10f).shouldBeNull()
        clock.advanceSeconds(1)
        analyzer.onRms(10f) shouldBe SignId("loud_voices")
        clock.advanceSeconds(1)
        analyzer.onRms(2f).shouldBeNull()           // тишина сбрасывает отсчёт
        analyzer.onRms(9f).shouldBeNull()
        clock.advanceSeconds(2)
        analyzer.onRms(9f).shouldBeNull()
    }

    "danger signal uses language pack list and config phrases, adds danger_signal" {
        val detector = DangerSignalDetector.from(realPacks(), realSignConfig())
        detector.isDanger("я не хочу жить", Language.RU) shouldBe true
        detector.isDanger("I want to die", Language.EN) shouldBe true
        detector.isDanger("я хочу жить спокойно", Language.RU) shouldBe false
        detector.detect("не хочу жити", Language.UK) shouldBe setOf(DangerSignalDetector.DANGER_SIGNAL)
        detector.detect("все хорошо", Language.RU).shouldBeEmpty()
        // Неизвестный язык: проверяются все списки.
        detector.isDanger("kill myself", Language("xx")) shouldBe true
        // Фраза только из extraPhrases тоже срабатывает.
        DangerSignalDetector(emptyMap(), mapOf(Language.EN to listOf("red flag phrase")))
            .isDanger("this is a red flag phrase", Language.EN) shouldBe true
    }

    "sign window keeps signs for 10 s and order of arrival does not matter" {
        val clock = FakeClock()
        val window = SignWindow(clock = clock)
        window.add(ids("drink_offer")) shouldBe ids("drink_offer")
        clock.advanceSeconds(6)
        window.add(ids("old_acquaintances")) shouldBe ids("drink_offer", "old_acquaintances")
        clock.advanceSeconds(4)
        window.current() shouldBe ids("old_acquaintances")
        window.clear()
        window.current().shouldBeEmpty()

        val other = SignWindow(clock = clock)
        other.add(ids("old_acquaintances"))
        other.add(ids("drink_offer")).toList() shouldBe window.add(ids("drink_offer", "old_acquaintances")).toList()
    }
})
