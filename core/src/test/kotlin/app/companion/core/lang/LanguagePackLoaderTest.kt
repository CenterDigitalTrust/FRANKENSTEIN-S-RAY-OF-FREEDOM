package app.companion.core.lang

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.filter.TextType
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainKeys
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File

/** Читает `lang/` из корня проекта; путь задаёт core/build.gradle.kts. */
internal fun projectLangSource(): LangFileSource {
    val dir = File(System.getProperty("companion.langDir") ?: "../lang")
    return LangFileSource {
        dir.listFiles().orEmpty().filter { it.isFile }.map { LangFile(it.name, it.readText(Charsets.UTF_8)) }
    }
}

internal fun realPacks(): Map<Language, LanguagePack> = LanguagePackLoader.loadAll(projectLangSource()).packs

private const val MINIMAL = """
{
  "language": "xx", "unknownKey": {"a": 1},
  "assumptionMarkers": ["maybe"],
  "forbidden": {"LEGAL_GUARANTEE": ["g"], "EVASION_ADVICE": ["e"], "DIAGNOSIS": ["d"], "PUNISHMENT": ["p"], "ACCUSATION": ["a"]},
  "actions": [{"lemma": "leave", "forms": ["leave"]}],
  "supports": ["s"], "praise": ["p"], "dangerSignals": ["d"],
  "legalTopics": [{"phrase": "is it legal", "kind": "LEGAL"}],
  "dismissCommands": ["ok"], "whyPhrases": ["why"], "imperativeStarts": ["call"],
  "lawyerRedirects": ["Ask a lawyer."], "supportPhrases": ["I am here."], "stopwords": ["The"],
  "fallbacks": {
    "PROMPT": {"informal": "p"}, "QUESTION": {"informal": "q", "formal": "Q"},
    "ANSWER": {"informal": "a"}, "RECOMMENDATION": {"informal": "r"}
  },
  "templates": {TEMPLATES}
}
"""

private fun minimal(dropTemplate: String? = null): String {
    val templates = BaseModeTemplates.REQUIRED_KEYS.filter { it != dropTemplate }
        .joinToString(",") { "\"$it\": {\"informal\": \"t-$it\"}" }
    return MINIMAL.replace("{TEMPLATES}", "{$templates}")
}

class LanguagePackLoaderTest : StringSpec({
    "real lang/uk.json, ru.json, en.json load without errors" {
        val result = LanguagePackLoader.loadAll(projectLangSource())
        result.errors.shouldBeEmpty()
        result.packs.shouldContainKeys(Language.UK, Language.RU, Language.EN)
        for (pack in result.packs.values) {
            pack.lists.forbidden.keys shouldBe ForbiddenCategory.entries.toSet()
            TextType.entries.forEach { pack.fallbacks.text(it, AddressForm.FORMAL).isNotBlank() shouldBe true }
            BaseModeTemplates.REQUIRED_KEYS.forEach { pack.templates.has(it) shouldBe true }
        }
        realPacks().getValue(Language.RU).fallbacks.text(TextType.QUESTION, AddressForm.FORMAL) shouldBe
            "Что для вас сейчас важно?"
    }

    "unknown keys are ignored, tag comes from file name, formal falls back to informal" {
        val parsed = LanguagePackLoader.parse("xx.json", minimal())
        val pack = parsed.shouldBeInstanceOf<LanguagePackLoader.Parsed.Ok>().pack
        pack.language shouldBe Language("xx")
        pack.lists.stopwords shouldBe setOf("the")
        pack.fallbacks.text(TextType.PROMPT, AddressForm.FORMAL) shouldBe "p"
        pack.fallbacks.text(TextType.QUESTION, AddressForm.FORMAL) shouldBe "Q"
        pack.templates.text("greeting", AddressForm.FORMAL) shouldBe "t-greeting"
    }

    "missing or empty list is reported and gives no pack" {
        val noPraise = minimal().replace("\"praise\": [\"p\"],", "")
        val r1 = LanguagePackLoader.parse("xx.json", noPraise)
        r1.shouldBeInstanceOf<LanguagePackLoader.Parsed.Failed>().errors shouldContain
            LanguagePackError.MissingField("xx.json", "praise")

        val emptyStop = minimal().replace("[\"The\"]", "[]")
        LanguagePackLoader.parse("xx.json", emptyStop).shouldBeInstanceOf<LanguagePackLoader.Parsed.Failed>()

        val noCategory = minimal().replace("\"ACCUSATION\": [\"a\"]", "\"OTHER\": [\"a\"]")
        LanguagePackLoader.parse("xx.json", noCategory).shouldBeInstanceOf<LanguagePackLoader.Parsed.Failed>()
            .errors shouldContain LanguagePackError.MissingField("xx.json", "forbidden.ACCUSATION")

        val noTemplate = minimal(dropTemplate = "closing")
        LanguagePackLoader.parse("xx.json", noTemplate).shouldBeInstanceOf<LanguagePackLoader.Parsed.Failed>()
            .errors shouldContain LanguagePackError.MissingField("xx.json", "templates.closing")
    }

    "syntax errors and non-language files" {
        LanguagePackLoader.parse("xx.json", "{ not json").shouldBeInstanceOf<LanguagePackLoader.Parsed.Failed>()
            .errors.single().shouldBeInstanceOf<LanguagePackError.Syntax>()
        val source = LangFileSource {
            listOf(LangFile("xx.json", minimal()), LangFile("test-legal-questions.uk.txt", "q"), LangFile("bad.json", "{"))
        }
        val result = LanguagePackLoader.loadAll(source)
        result.packs.keys shouldContainExactly setOf(Language("xx"))
        result.errors.map { it.fileName } shouldContainExactly listOf("bad.json")
    }

    "availability offers only complete languages; new language needs no code change (19.5, 19.6)" {
        val xx = (LanguagePackLoader.parse("xx.json", minimal()) as LanguagePackLoader.Parsed.Ok).pack
        val packs = realPacks() + (xx.language to xx)
        LanguageAvailability(packs) { true }.availableLanguages().toSet() shouldBe
            setOf(Language.UK, Language.RU, Language.EN, Language("xx"))
        LanguageAvailability(packs) { it != Language.RU }.availableLanguages().toSet() shouldBe
            setOf(Language.UK, Language.EN, Language("xx"))
        val noUi = packs + (Language.EN to packs.getValue(Language.EN).copy(uiStringsComplete = false))
        LanguageAvailability(noUi) { true }.availableLanguages() shouldContainExactly
            noUi.keys.filter { it != Language.EN }
    }
})
