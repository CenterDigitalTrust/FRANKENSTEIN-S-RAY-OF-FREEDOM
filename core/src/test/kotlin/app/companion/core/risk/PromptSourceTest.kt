package app.companion.core.risk

import app.companion.core.FakeLlmClient
import app.companion.core.LlmBehavior
import app.companion.core.escalation.HelpContacts
import app.companion.core.escalation.VerifiedNumber
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.filter.TextType
import app.companion.core.lang.HeuristicLanguageDetector
import app.companion.core.lang.realPacks
import app.companion.core.llm.DisabledLlmClient
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.model.AddressForm
import app.companion.core.model.DialogueContext
import app.companion.core.model.Language
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.record.ReplacementEvent
import app.companion.core.scenario.BuiltInLibrary
import app.companion.core.scenario.ScenarioLibraryLoader
import app.companion.core.scenario.ScenarioParser
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

private val configDir = File(System.getProperty("companion.configDir") ?: "../config")
private val packs = realPacks()
private val library = ScenarioLibraryLoader(
    ScenarioParser(
        requiredLanguages = setOf(Language.UK, Language.RU, Language.EN),
        languagePacks = packs,
        allowedSubstitutions = ScenarioParser.substitutionKeys(File(configDir, "substitutions.json").readText(Charsets.UTF_8)),
        knownSources = ScenarioParser.sourceIds(File(configDir, "sources.json").readText(Charsets.UTF_8)),
    ),
).load { BuiltInLibrary.files }

/** Заведомо несуществующий тестовый номер. */
private const val TEST_HELPLINE = "000 000 000"
private val NOW = Timestamp(1_704_099_600, "Europe/Kyiv")

private fun scenario(id: String): Scenario = library.scenarios.single { it.id.value == id }
private fun matchOf(s: Scenario, level: Level = s.baseLevel) = Match(s, level, setOf(s.signs.first().id))
private fun ctx(form: AddressForm = AddressForm.INFORMAL) = DialogueContext(Language.RU, form, packs.getValue(Language.RU))

private fun TestScope.source(llm: LlmClient, contacts: HelpContacts = HelpContacts.NONE) = PromptSource(
    llm = llm,
    filter = ResponseFilter(
        packs,
        HeuristicLanguageDetector(packs),
        allowedPhones = { setOfNotNull(contacts.helpline?.number) },
        dispatcher = StandardTestDispatcher(testScheduler),
    ),
    format = FormatChecker(packs),
    requestBuilder = LlmRequestBuilder(packs),
    helpContacts = { contacts },
)

@OptIn(ExperimentalCoroutinesApi::class)
class PromptSourceTest : StringSpec({
    val yellow = library.scenarios.first { it.baseLevel == Level.YELLOW || it.baseLevel == Level.ORANGE }
    val good = "Похоже, сейчас непросто. Сделай паузу."

    "no key: every scenario S01-S14 gets its static prompt in ru informal (23.6)" {
        runTest {
            val ps = source(DisabledLlmClient())
            library.scenarios.map { it.id.value } shouldBe (1..14).map { "S%02d".format(it) }
            for (s in library.scenarios) {
                val out = ps.dayPrompt(matchOf(s), emptySet(), ctx(), NOW).shouldBeInstanceOf<PromptOutcome.Speak>()
                out.source shouldBe TextSource.STATIC
                out.replacements.shouldBeEmpty()
                val expected = (s.staticPromptWithoutHelpline ?: s.staticPrompt).getValue(Language.RU).informal
                    .takeIf { s.id.value == "S11" } ?: s.staticPrompt.getValue(Language.RU).informal
                out.text shouldBe expected
            }
        }
    }

    "good LLM text with an assumption marker is spoken as LLM" {
        runTest {
            val out = source(FakeLlmClient(LlmBehavior.Text(good))).dayPrompt(matchOf(yellow), emptySet(), ctx(), NOW)
            out shouldBe PromptOutcome.Speak(good, TextSource.LLM, emptyList())
        }
    }

    "LLM text with a forbidden expression is replaced by the static prompt with an event (17.6, 17.7)" {
        runTest {
            val llm = FakeLlmClient(LlmBehavior.Text("Похоже, тебе ничего не будет. Сделай паузу."))
            val out = source(llm).dayPrompt(matchOf(yellow), emptySet(), ctx(), NOW).shouldBeInstanceOf<PromptOutcome.Speak>()
            out.source shouldBe TextSource.STATIC
            out.text shouldBe yellow.staticPrompt.getValue(Language.RU).informal
            out.replacements shouldContainExactly listOf(ReplacementEvent(NOW, TextType.PROMPT, "LEGAL_GUARANTEE"))
        }
    }

    "LLM text without an assumption marker is replaced by the static prompt with an event (11.2)" {
        runTest {
            val llm = FakeLlmClient(LlmBehavior.Text("Сейчас непросто. Сделай паузу."))
            val out = source(llm).dayPrompt(matchOf(yellow), emptySet(), ctx(), NOW).shouldBeInstanceOf<PromptOutcome.Speak>()
            out.source shouldBe TextSource.STATIC
            out.replacements shouldContainExactly
                listOf(ReplacementEvent(NOW, TextType.PROMPT, "MISSING_ASSUMPTION_MARKER"))
        }
    }

    "LLM slower than 3 s falls back to the static prompt without retry (16.6)" {
        runTest {
            val llm = FakeLlmClient(LlmBehavior.Delay(3_500, LlmBehavior.Text(good)))
            val out = source(llm).dayPrompt(matchOf(yellow), emptySet(), ctx(), NOW).shouldBeInstanceOf<PromptOutcome.Speak>()
            out.source shouldBe TextSource.STATIC
            out.replacements.shouldBeEmpty()
            llm.payloads.size shouldBe 1
            testScheduler.currentTime shouldBe 3_000L
        }
    }

    "S11 with a configured helpline gets the number substituted, LLM not called (18.12)" {
        runTest {
            val contacts = HelpContacts(null, null, VerifiedNumber(TEST_HELPLINE, LocalDate.of(2024, 1, 1), "test"), null)
            val llm = FakeLlmClient(LlmBehavior.Text(good))
            val s11 = scenario("S11")
            val out = source(llm, contacts).dayPrompt(matchOf(s11, Level.RED), emptySet(), ctx(), NOW)
                .shouldBeInstanceOf<PromptOutcome.Speak>()
            out.text shouldContain TEST_HELPLINE
            out.text shouldNotContain PromptSource.HELPLINE_PLACEHOLDER
            out.source shouldBe TextSource.STATIC
            llm.payloads.shouldBeEmpty()
        }
    }

    "S11 without a helpline uses the no-number variant (18.13)" {
        runTest {
            val s11 = scenario("S11")
            source(DisabledLlmClient()).staticPrompt(matchOf(s11, Level.RED), ctx()) shouldBe
                s11.staticPromptWithoutHelpline!!.getValue(Language.RU).informal
        }
    }

    "formal address form applies to the static prompt and the LLM request (11.4)" {
        runTest {
            val llm = FakeLlmClient()
            val s01 = scenario("S01")
            val out = source(llm).dayPrompt(matchOf(s01), emptySet(), ctx(AddressForm.FORMAL), NOW)
                .shouldBeInstanceOf<PromptOutcome.Speak>()
            out.text shouldBe s01.staticPrompt.getValue(Language.RU).formal
            llm.payloads.single().addressForm shouldBe AddressForm.FORMAL
        }
    }
})
