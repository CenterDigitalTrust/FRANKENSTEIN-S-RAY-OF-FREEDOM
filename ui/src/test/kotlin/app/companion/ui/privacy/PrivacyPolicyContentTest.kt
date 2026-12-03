package app.companion.ui.privacy

import app.companion.core.consent.ConsentPolicy
import app.companion.core.consent.ConsentState
import app.companion.core.consent.InformedConsent
import app.companion.core.model.Language
import app.companion.core.platform.SpeechDisclosure
import app.companion.core.time.Timestamp
import app.companion.ui.R
import app.companion.ui.consent.ConsentText
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import java.io.File
import java.time.LocalDate
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Политика_конфиденциальности на трёх Обязательных_языках (25.5–25.19).
 * Обычный JVM-тест, как `BrandingStringsTest`: `:ui` не зависит от Robolectric, поэтому тест читает
 * `privacy_policy.xml` и `strings.xml` из `values`, `values-ru`, `values-uk` напрямую. Идентификаторы
 * `R.string` из [PrivacyPolicy.Section] переводятся в имена ресурсов отражением класса `R.string`.
 * Рабочая папка теста — `ui/`.
 */
private val RES = File("src/main/res")
private val LANGUAGE_DIRS = mapOf("en" to "values", "ru" to "values-ru", "uk" to "values-uk")
private val LOCALES = mapOf("en" to Locale.ENGLISH, "ru" to Locale.forLanguageTag("ru"), "uk" to Locale.forLanguageTag("uk"))

/** Простые экранирования ресурсов Android: `\'`, `\"`, `\n`, `\\`. */
private fun unescape(raw: String): String = buildString {
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c == '\\' && i + 1 < raw.length) {
            append(if (raw[i + 1] == 'n') '\n' else raw[i + 1])
            i += 2
        } else {
            append(c)
            i++
        }
    }
}

/** Строки `<string>` одного файла в порядке файла. */
private fun readStrings(file: File): LinkedHashMap<String, String> {
    val result = linkedMapOf<String, String>()
    val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    val children = root.childNodes
    for (i in 0 until children.length) {
        val el = children.item(i) as? Element ?: continue
        if (el.tagName == "string") result[el.getAttribute("name")] = unescape(el.textContent)
    }
    return result
}

private val POLICY = LANGUAGE_DIRS.mapValues { (_, dir) -> readStrings(File(RES, "$dir/privacy_policy.xml")) }
private val UI_STRINGS = LANGUAGE_DIRS.mapValues { (_, dir) -> readStrings(File(RES, "$dir/strings.xml")) }

/** Имя ресурса по идентификатору `R.string`. */
private val RESOURCE_NAMES: Map<Int, String> =
    R.string::class.java.fields.associate { field -> field.getInt(null) to field.name }

private fun name(id: Int): String = RESOURCE_NAMES[id] ?: error("no R.string name for id $id")

private fun policy(language: String, key: String): String =
    POLICY.getValue(language)[key] ?: error("no $key in ${LANGUAGE_DIRS[language]}/privacy_policy.xml")

private fun body(language: String, section: PrivacyPolicy.Section): String = policy(language, name(section.body))

/** Весь текст политики в том порядке, в каком его показывает `PrivacyPolicyScreen`. */
private fun fullText(language: String): String = buildList {
    add(String.format(Locale.ROOT, policy(language, "privacy_version_line"), PrivacyPolicy.VERSION, PrivacyPolicy.DATE))
    add(policy(language, "privacy_intro"))
    PrivacyPolicy.Section.entries.forEach { add(policy(language, name(it.title))); add(body(language, it)) }
}.joinToString("\n")

class PrivacyPolicyContentTest : FunSpec({
    test("every section has a non-empty title and text in each language file, without fallback (25.15, 25.19)") {
        for ((language, dir) in LANGUAGE_DIRS) {
            for (section in PrivacyPolicy.Section.entries) {
                for (key in listOf(name(section.title), name(section.body))) {
                    withClue("$dir/privacy_policy.xml: $key") {
                        val text = POLICY.getValue(language)[key]
                        text shouldNotBe null
                        text!!.isNotBlank() shouldBe true
                    }
                }
            }
        }
    }

    test("all three files have the same keys in the same order (25.15)") {
        val english = POLICY.getValue("en").keys.toList()
        english.isNotEmpty() shouldBe true
        for (language in listOf("ru", "uk")) {
            withClue(language) { POLICY.getValue(language).keys.toList() shouldBe english }
        }
    }

    test("section titles are numbered in the order of PrivacyPolicy.Section in every language (25.15)") {
        for (language in LANGUAGE_DIRS.keys) {
            PrivacyPolicy.Section.entries.forEachIndexed { index, section ->
                withClue("$language/${section.name}") { policy(language, name(section.title)) shouldStartWith "${index + 1}. " }
            }
        }
    }

    test("responsible party, contact and key facts are present and unchanged in every language (25.6–25.13)") {
        for (language in LANGUAGE_DIRS.keys) {
            withClue(language) {
                val responsible = body(language, PrivacyPolicy.Section.RESPONSIBLE)
                responsible shouldContain "NGO Center for Digital Trust"
                responsible shouldContain "46286915"
                responsible shouldContain "admin@digitaltrust.living"
                body(language, PrivacyPolicy.Section.RIGHTS) shouldContain "admin@digitaltrust.living"
                val leaves = body(language, PrivacyPolicy.Section.LEAVES_DEVICE)
                leaves shouldContain "store: false"
                leaves shouldContain "HTTPS"
                leaves shouldContain "OpenAI"
                leaves shouldContain "Google ML Kit"
                leaves shouldContain "Android 11–12"
                leaves shouldContain "Google"
                body(language, PrivacyPolicy.Section.STORED) shouldContain "Android Keystore"
                val retention = body(language, PrivacyPolicy.Section.RETENTION)
                for (days in listOf("7", "30", "90")) retention shouldContain days
            }
        }
    }

    test("version line shows the policy version and the date parses as an ISO date (25.5)") {
        LocalDate.parse(PrivacyPolicy.DATE) shouldBe PrivacyPolicy.date
        for ((language, locale) in LOCALES) {
            withClue(language) {
                val date = PrivacyPolicy.formattedDate(locale)
                date shouldContain PrivacyPolicy.date.year.toString()
                val line = String.format(Locale.ROOT, policy(language, "privacy_version_line"), PrivacyPolicy.VERSION, date)
                line shouldContain PrivacyPolicy.VERSION
                line shouldContain date
                fullText(language) shouldContain PrivacyPolicy.VERSION
            }
        }
    }

    test("consent screen shows the policy version and date, and all three entry points have a label (25.16, 24.8, 25.4)") {
        for ((language, locale) in LOCALES) {
            val strings = UI_STRINGS.getValue(language)
            withClue(language) {
                val template = strings["consent_policy_line"]
                template shouldNotBe null
                val line = String.format(Locale.ROOT, template!!, PrivacyPolicy.VERSION, PrivacyPolicy.formattedDate(locale))
                line shouldContain PrivacyPolicy.VERSION
                line shouldContain PrivacyPolicy.date.year.toString()
                for (key in listOf("consent_privacy_button", "about_privacy_button", "settings_privacy")) {
                    withClue(key) { strings[key]?.isNotBlank() shouldBe true }
                }
            }
        }
    }

    test("consent text version includes the policy version (25.17)") {
        PrivacyPolicy.VERSION shouldBe "1.1"
        ConsentText.VERSION shouldBe "consent-v3+policy-1.1"
        ConsentText.VERSION shouldEndWith "policy-${PrivacyPolicy.VERSION}"
    }

    test("consent given for another policy version is not valid, so the consent screen is shown again (25.18)") {
        fun consentFor(version: String) = ConsentState.Initial.copy(
            informed = InformedConsent(Timestamp(1_700_000_000, "Europe/Kyiv"), version, Language.UK),
        )
        ConsentPolicy.isValid(consentFor(ConsentText.VERSION), ConsentText.VERSION) shouldBe true
        ConsentPolicy.mustShowConsentScreen(consentFor("consent-v2+policy-1.0"), ConsentText.VERSION) shouldBe true
        ConsentPolicy.mustShowConsentScreen(consentFor("consent-v2+policy-0.9"), ConsentText.VERSION) shouldBe true
        ConsentPolicy.mustShowConsentScreen(consentFor("consent-v1"), ConsentText.VERSION) shouldBe true
    }

    test("cloud speech disclosure string is present on all three languages and gated below API 33 (1.14)") {
        for ((language, dir) in LANGUAGE_DIRS) {
            withClue("$dir/strings.xml: consent_cloud_speech_disclosure") {
                val disclosure = UI_STRINGS.getValue(language)["consent_cloud_speech_disclosure"]
                disclosure shouldNotBe null
                disclosure!!.isNotBlank() shouldBe true
                disclosure shouldContain "Android 11–12"
                disclosure shouldContain "Google"
            }
        }
        SpeechDisclosure.requiresCloudDisclosure(30) shouldBe true
        SpeechDisclosure.requiresCloudDisclosure(32) shouldBe true
        SpeechDisclosure.requiresCloudDisclosure(33) shouldBe false
    }
})
