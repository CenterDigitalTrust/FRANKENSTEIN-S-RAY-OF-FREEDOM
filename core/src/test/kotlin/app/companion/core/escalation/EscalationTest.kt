package app.companion.core.escalation

import app.companion.core.FakeClock
import app.companion.core.InMemorySessionStore
import app.companion.core.lang.realPacks
import app.companion.core.model.Language
import app.companion.core.model.Language.Companion.RU
import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.model.ScenarioId
import app.companion.core.record.ActiveSessionRecord
import app.companion.core.record.EscalationEvent
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.CloseReason
import app.companion.core.record.SessionRecorder
import app.companion.core.speech.OutputRoute
import app.companion.core.speech.SpeakResult
import app.companion.core.speech.TtsReadiness
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Timestamp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

// Только заведомо фиктивные номера.
private const val CURATOR = "000111"
private const val TRUSTED = "000222"
private const val HELPLINE = "000333"
private const val EMERGENCY = "000444"
private val checked = LocalDate.parse("2024-01-01")

private fun contacts(
    curator: String? = CURATOR,
    trusted: String? = TRUSTED,
    helpline: String? = HELPLINE,
    emergency: String? = EMERGENCY,
    verifiedAt: LocalDate = checked,
) = HelpContacts(
    curator, trusted,
    helpline?.let { VerifiedNumber(it, verifiedAt, "test") },
    emergency?.let { VerifiedNumber(it, verifiedAt, "test") },
)

private fun scenario(id: String, level: Level) = Scenario(
    id = ScenarioId(id),
    name = mapOf(RU to "Тестовый сценарий $id"),
    signs = emptyList(),
    baseLevel = level,
    elevation = null,
    staticPrompt = emptyMap(),
    safeAction = emptyMap(),
    safeInaction = emptyMap(),
    escalation = level == Level.RED,
    eveningQuestions = emptyMap(),
    sources = listOf("src"),
    riskFactors = emptyList(),
)

private class FakeVoice(private val scope: TestScope) : VoiceOutput {
    val spoken = mutableListOf<Pair<String, Long>>()
    override suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult {
        check(route == OutputRoute.PRIVATE_ONLY) { "escalation phrases go only to the private route" }
        spoken += text to scope.currentTime
        return SpeakResult.Completed
    }
    override fun stop() = Unit
    override fun readiness(language: Language) = TtsReadiness.READY
    override val speaking: StateFlow<Boolean> = MutableStateFlow(false)
}

private class FakeUi(private val scope: TestScope) : HelpUi {
    val red = mutableListOf<Triple<Set<ContactRole>, CuratorNotifyStatus?, Long>>()
    val orange = mutableListOf<Pair<Set<ContactRole>, Long>>()
    var notNotifiedShown = 0
    override fun showOrangeOffer(buttons: Set<ContactRole>) { orange += buttons to scope.currentTime }
    override fun showRedHelp(buttons: Set<ContactRole>, curatorStatus: CuratorNotifyStatus?) {
        red += Triple(buttons, curatorStatus, scope.currentTime)
    }
    override fun showCuratorNotNotified() { notNotifiedShown++ }
    override val userFeelsBetter = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    override val dialedRoles = MutableSharedFlow<ContactRole>(extraBufferCapacity = 8)
}

private class FakeNotifier(
    private val scope: TestScope,
    override val available: Boolean = true,
    private val result: Boolean = true,
    private val delayMs: Long = 1_000,
) : CuratorNotifier {
    val calls = mutableListOf<Triple<String, Timestamp, Long>>()
    override suspend fun notify(scenarioName: String, at: Timestamp): Boolean {
        delay(delayMs)
        calls += Triple(scenarioName, at, scope.currentTime)
        return result
    }
}

private class FakeCalls : CallLauncher {
    val dialed = mutableListOf<ContactRole>()
    override fun dial(role: ContactRole) { dialed += role }
}

private class Harness(
    val test: TestScope,
    contacts: HelpContacts = contacts(),
    consent: Boolean = true,
    val notifier: FakeNotifier = FakeNotifier(test),
) {
    val clock = FakeClock()
    val store = InMemorySessionStore()
    val recorder = SessionRecorder(store, clock, sleeper = {}, newId = { RecordId("r1") })
    val voice = FakeVoice(test)
    val ui = FakeUi(test)
    val calls = FakeCalls()
    val support = SupportPhraseScheduler(voice, { listOf("Фраза один.", "Фраза два.") }, { RU })
    val manager = EscalationManager(
        policy = EscalationPolicy(), notifier = notifier, ui = ui, voice = voice, calls = calls,
        recorder = recorder, curatorConsent = { consent }, contacts = { contacts }, language = { RU },
        support = support, clock = clock, scope = test.backgroundScope,
    )

    suspend fun events(): List<EscalationEvent> {
        recorder.close(CloseReason.USER_STOP)
        return (store.get(RecordId("r1")) as ActiveSessionRecord).escalations
    }
}

private val at = Timestamp(1_704_099_600, "Europe/Kyiv")
private val red = scenario("S11", Level.RED)

class EscalationPolicyTest : StringSpec({
    val policy = EscalationPolicy()

    "red shows only roles with a configured number" {
        policy.buttons(Level.RED, contacts()) shouldBe ContactRole.entries.toSet()
        policy.buttons(Level.RED, contacts(curator = null, trusted = " ")) shouldBe
            setOf(ContactRole.HELPLINE, ContactRole.EMERGENCY)
        policy.buttons(Level.RED, contacts(helpline = null, emergency = null)) shouldBe
            setOf(ContactRole.CURATOR, ContactRole.TRUSTED_PERSON)
        policy.buttons(Level.RED, HelpContacts.NONE).shouldBeEmpty()
    }

    "orange shows only the curator; green and yellow show nothing" {
        policy.buttons(Level.ORANGE, contacts()) shouldBe setOf(ContactRole.CURATOR)
        policy.buttons(Level.ORANGE, contacts(curator = null)).shouldBeEmpty()
        policy.buttons(Level.GREEN, contacts()).shouldBeEmpty()
        policy.buttons(Level.YELLOW, contacts()).shouldBeEmpty()
    }

    "stale verification warning after 180 days" {
        val c = contacts(verifiedAt = checked)
        policy.staleWarning(c, checked.plusDays(180)) shouldBe false
        policy.staleWarning(c, checked.plusDays(181)) shouldBe true
        policy.staleWarning(contacts(helpline = null, emergency = null), checked.plusDays(999)) shouldBe false
        policy.notices(c, checked.plusDays(181)) shouldBe setOf(ContactNotice.VERIFICATION_STALE)
    }

    "not configured notices and S11 without helpline number" {
        val c = contacts(helpline = null, emergency = null)
        policy.notices(c, checked) shouldBe setOf(ContactNotice.HELPLINE_NOT_CONFIGURED, ContactNotice.EMERGENCY_NOT_CONFIGURED)
        policy.helplineForPrompt(c) shouldBe null
        policy.helplineForPrompt(contacts()) shouldBe HELPLINE
    }

    "shipped help-contacts config has no numbers" {
        val dir = System.getProperty("companion.configDir")
        val config = HelpContactsConfig.parse(java.io.File(dir, "help-contacts.json").readText())
        config.helpline shouldBe null
        config.emergency shouldBe null
    }

    "toString does not expose numbers" {
        contacts().toString() shouldNotContain CURATOR
        contacts().helpline.toString() shouldNotContain HELPLINE
    }
})

class EscalationManagerTest : StringSpec({

    "red: help UI at once, curator notified with name and time, event without numbers" {
        runTest {
            val h = Harness(this)
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.onRed(red, at)
            h.ui.red.single() shouldBe Triple(ContactRole.entries.toSet(), null, 0L)
            advanceTimeBy(1_500); runCurrent()

            h.notifier.calls.single().let { (name, time, sentAt) ->
                name shouldBe "Тестовый сценарий S11"
                time shouldBe at
                (sentAt <= 10_000) shouldBe true
            }
            val event = h.events().single()
            event.level shouldBe Level.RED
            event.scenarioId shouldBe "S11"
            event.curatorStatus shouldBe CuratorNotifyStatus.SENT
            event.shownButtons.toSet() shouldBe ContactRole.entries.toSet()
            val json = Json.encodeToString(EscalationEvent.serializer(), event)
            listOf(CURATOR, TRUSTED, HELPLINE, EMERGENCY).forEach { json shouldNotContain it }
        }
    }

    "consent off: no notify, status NOT_ENABLED" {
        runTest {
            val h = Harness(this, consent = false)
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.onRed(red, at)
            runCurrent()
            h.notifier.calls.shouldBeEmpty()
            h.ui.red.single().second shouldBe CuratorNotifyStatus.NOT_ENABLED
            h.events().single().curatorStatus shouldBe CuratorNotifyStatus.NOT_ENABLED
        }
    }

    "notify failure: NOT_DELIVERED, message shown, buttons stay" {
        runTest {
            val h = Harness(this, notifier = FakeNotifier(this, result = false))
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.onRed(red, at)
            advanceTimeBy(2_000); runCurrent()
            h.ui.notNotifiedShown shouldBe 1
            h.ui.red shouldHaveSize 1
            h.events().single().curatorStatus shouldBe CuratorNotifyStatus.NOT_DELIVERED
        }
    }

    "notify timeout after 10 s counts as NOT_DELIVERED" {
        runTest {
            val h = Harness(this, notifier = FakeNotifier(this, delayMs = 60_000))
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.onRed(red, at)
            advanceTimeBy(10_001); runCurrent()
            h.ui.notNotifiedShown shouldBe 1
            h.events().single().curatorStatus shouldBe CuratorNotifyStatus.NOT_DELIVERED
        }
    }

    "dial press stops support, launches call and is recorded by role" {
        runTest {
            val h = Harness(this)
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.onRed(red, at)
            runCurrent()
            h.ui.dialedRoles.emit(ContactRole.HELPLINE)
            runCurrent()
            advanceTimeBy(5 * 60_000); runCurrent()
            h.calls.dialed shouldContainExactly listOf(ContactRole.HELPLINE)
            h.voice.spoken.shouldBeEmpty()
            h.events().single().pressedRoles shouldContainExactly listOf(ContactRole.HELPLINE)
        }
    }

    "orange: curator offer by voice and call button right after speech" {
        runTest {
            val h = Harness(this)
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.afterSpoken(Level.ORANGE, scenario("S05", Level.ORANGE))
            h.ui.orange.single() shouldBe (setOf(ContactRole.CURATOR) to 0L)
            h.voice.spoken.single().first shouldBe CuratorOfferTexts.forLanguage(RU)
            h.notifier.calls.shouldBeEmpty()
            h.events().single().let {
                it.level shouldBe Level.ORANGE
                it.curatorStatus shouldBe CuratorNotifyStatus.NOT_ENABLED
            }
        }
    }

    "green and yellow: nothing extra; orange without curator: no offer" {
        runTest {
            val h = Harness(this, contacts = contacts(curator = null))
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.afterSpoken(Level.GREEN, scenario("S01", Level.GREEN))
            h.manager.afterSpoken(Level.YELLOW, scenario("S02", Level.YELLOW))
            h.manager.afterSpoken(Level.ORANGE, scenario("S05", Level.ORANGE))
            advanceUntilIdle()
            h.ui.orange.shouldBeEmpty()
            h.ui.red.shouldBeEmpty()
            h.voice.spoken.shouldBeEmpty()
            h.events().shouldBeEmpty()
        }
    }
})

class SupportPhraseSchedulerTest : StringSpec({

    "one phrase every 60 s, at most 10" {
        runTest {
            val voice = FakeVoice(this)
            val phrases = realPacks().getValue(RU).lists.supportPhrases
            val s = SupportPhraseScheduler(voice, { phrases }, { RU })
            s.start(backgroundScope)
            advanceTimeBy(59_999); runCurrent()
            voice.spoken.shouldBeEmpty()
            advanceTimeBy(20 * 60_000L); runCurrent()
            voice.spoken shouldHaveSize 10
            voice.spoken.map { it.second } shouldBe (1..10).map { it * 60_000L }
            voice.spoken.forEach { (text, _) -> (text in phrases) shouldBe true }
            s.spokenCount shouldBe 10
        }
    }

    "stops after «Мне лучше»" {
        runTest {
            val h = Harness(this)
            h.recorder.open(RecordKind.ACTIVE_SESSION)
            h.manager.onRed(red, at)
            advanceTimeBy(130_000); runCurrent()
            h.voice.spoken shouldHaveSize 2
            h.ui.userFeelsBetter.emit(Unit)
            runCurrent()
            advanceTimeBy(10 * 60_000L); runCurrent()
            h.voice.spoken shouldHaveSize 2
            h.support.isRunning shouldBe false
        }
    }
})
