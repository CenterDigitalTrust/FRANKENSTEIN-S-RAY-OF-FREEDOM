package app.companion.ui.help

import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifyStatus
import app.companion.core.escalation.HelpContacts
import app.companion.core.escalation.VerifiedNumber
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** Сборщики событий в отдельной области на UnconfinedTestDispatcher: события доходят сразу. */
@OptIn(ExperimentalCoroutinesApi::class)
private inline fun collecting(block: CollectorScope.() -> Unit) {
    val scope = CoroutineScope(UnconfinedTestDispatcher())
    try {
        CollectorScope(scope).block()
    } finally {
        scope.cancel()
    }
}

private class CollectorScope(val scope: CoroutineScope)

@OptIn(ExperimentalCoroutinesApi::class)
class HelpViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    // Фиктивные номера только для теста.
    val verified = LocalDate.of(2026, 1, 10)
    val all = HelpContacts(
        curator = "000111",
        trustedPerson = "000222",
        helpline = VerifiedNumber("000333", verified, "test"),
        emergency = VerifiedNumber("000444", verified, "test"),
    )
    val dummyNumbers = listOf("000111", "000222", "000333", "000444")

    class Fixture(contacts: HelpContacts) {
        val controller = HelpController()
        val dialed = mutableListOf<ContactRole>()
        val vm = HelpViewModel(controller, { contacts }, { dialed += it })
    }

    test("opened by the user: only roles with a configured number are shown") {
        val f = Fixture(HelpContacts(curator = null, trustedPerson = "000222", helpline = null, emergency = null))
        f.vm.state.value.mode shouldBe HelpMode.NONE
        f.vm.state.value.buttons shouldContainExactly listOf(ContactRole.TRUSTED_PERSON)
        f.vm.state.value.showFeelsBetter.shouldBeFalse()
    }

    test("opened by the user with no contacts: no buttons") {
        Fixture(HelpContacts.NONE).vm.state.value.buttons.shouldBeEmpty()
    }

    test("red level shows the buttons from EscalationManager in fixed order") {
        val f = Fixture(all)
        f.controller.showRedHelp(setOf(ContactRole.EMERGENCY, ContactRole.CURATOR), CuratorNotifyStatus.NOT_ENABLED)
        val s = f.vm.state.value
        s.mode shouldBe HelpMode.RED_HELP
        s.buttons shouldContainExactly listOf(ContactRole.CURATOR, ContactRole.EMERGENCY)
        s.showFeelsBetter.shouldBeTrue()
        s.curator shouldBe CuratorLine.NONE
    }

    test("orange offer shows only the curator button and no 'I feel better'") {
        val f = Fixture(all)
        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), null)
        f.vm.state.value.mode shouldBe HelpMode.ORANGE_OFFER
        f.vm.state.value.buttons shouldContainExactly listOf(ContactRole.CURATOR)
        f.vm.state.value.showFeelsBetter.shouldBeFalse()
    }

    test("press during red level reports the role to dialedRoles; EscalationManager dials") {
        collecting {
            val f = Fixture(all)
            val roles = mutableListOf<ContactRole>()
            val job = f.controller.dialedRoles.onEach { roles += it }.launchIn(scope)
            f.controller.showRedHelp(setOf(ContactRole.CURATOR, ContactRole.HELPLINE), null)

            f.vm.onCall(ContactRole.HELPLINE)
            f.vm.onCall(ContactRole.TRUSTED_PERSON) // кнопки нет на экране

            roles shouldContainExactly listOf(ContactRole.HELPLINE)
            f.dialed.shouldBeEmpty()
            job.cancel()
        }
    }

    test("press when opened by the user calls the dial callback") {
        collecting {
            val f = Fixture(all)
            val roles = mutableListOf<ContactRole>()
            val job = f.controller.dialedRoles.onEach { roles += it }.launchIn(scope)

            f.vm.onCall(ContactRole.EMERGENCY)

            f.dialed shouldContainExactly listOf(ContactRole.EMERGENCY)
            roles.shouldBeEmpty()
            job.cancel()
        }
    }

    test("'I feel better' emits userFeelsBetter and keeps the buttons") {
        collecting {
            val f = Fixture(all)
            var count = 0
            val job = f.controller.userFeelsBetter.onEach { count++ }.launchIn(scope)
            f.controller.showRedHelp(setOf(ContactRole.CURATOR), CuratorNotifyStatus.NOT_ENABLED)

            f.vm.onFeelsBetter()

            count shouldBe 1
            f.vm.state.value.feelsBetter.shouldBeTrue()
            f.vm.state.value.buttons shouldContainExactly listOf(ContactRole.CURATOR)
            job.cancel()
        }
    }

    test("curator not notified: message shown, buttons stay") {
        val f = Fixture(all)
        f.controller.showRedHelp(setOf(ContactRole.CURATOR, ContactRole.EMERGENCY), null)
        f.controller.showCuratorNotNotified()
        f.vm.state.value.curator shouldBe CuratorLine.NOT_NOTIFIED
        f.vm.state.value.buttons shouldContainExactly listOf(ContactRole.CURATOR, ContactRole.EMERGENCY)
    }

    test("closing resets to the manual state") {
        val f = Fixture(all)
        f.controller.showRedHelp(setOf(ContactRole.CURATOR), CuratorNotifyStatus.NOT_DELIVERED)
        f.vm.onClose()
        f.vm.state.value.mode shouldBe HelpMode.NONE
        f.vm.state.value.curator shouldBe CuratorLine.NONE
        f.vm.state.value.buttons shouldContainExactly ContactRole.entries
    }

    test("red level: support phrase shown as text keeps only the last phrase") {
        val f = Fixture(all)
        f.controller.showRedHelp(setOf(ContactRole.CURATOR), CuratorNotifyStatus.NOT_ENABLED)
        f.vm.state.value.supportPhrase shouldBe null

        f.controller.showSupportPhrase("I am here with you.")
        f.controller.showSupportPhrase("Breathe slowly.")

        val s = f.vm.state.value
        s.supportPhrase shouldBe "Breathe slowly."
        s.mode shouldBe HelpMode.RED_HELP
        s.buttons shouldContainExactly listOf(ContactRole.CURATOR)
    }

    test("support phrase stays after 'I feel better' and the curator line update") {
        val f = Fixture(all)
        f.controller.showRedHelp(setOf(ContactRole.CURATOR), null)
        f.controller.showSupportPhrase("I am here with you.")
        f.controller.showCuratorNotNotified()
        f.vm.onFeelsBetter()
        f.vm.state.value.supportPhrase shouldBe "I am here with you."
        f.vm.state.value.curator shouldBe CuratorLine.NOT_NOTIFIED
    }

    test("support phrase outside the red help screen is not kept") {
        val f = Fixture(all)
        f.controller.showSupportPhrase("I am here with you.")
        f.vm.state.value.supportPhrase shouldBe null

        f.controller.showRedHelp(setOf(ContactRole.CURATOR), null)
        f.controller.showSupportPhrase("I am here with you.")
        f.vm.onClose()
        f.controller.showSupportPhrase("Breathe slowly.")
        f.vm.state.value.mode shouldBe HelpMode.NONE
        f.vm.state.value.supportPhrase shouldBe null
    }

    test("new red level starts without the previous support phrase") {
        val f = Fixture(all)
        f.controller.showRedHelp(setOf(ContactRole.CURATOR), null)
        f.controller.showSupportPhrase("I am here with you.")
        f.controller.showRedHelp(setOf(ContactRole.CURATOR), null)
        f.vm.state.value.supportPhrase shouldBe null
    }

    test("orange offer keeps the offer text; null when the offer is spoken") {
        val f = Fixture(all)
        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), "You can call your curator.")
        f.vm.state.value.offerText shouldBe "You can call your curator."

        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), null)
        f.vm.state.value.offerText shouldBe null
    }

    test("second orange call after a cut-off voice offer only updates the text") {
        val f = Fixture(all)
        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), null)
        val before = f.vm.state.value
        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), "You can call your curator.")
        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), "You can call your curator.")
        f.vm.state.value shouldBe before.copy(offerText = "You can call your curator.")
    }

    test("orange offer does not replace an open red help screen") {
        val f = Fixture(all)
        f.controller.showRedHelp(ContactRole.entries.toSet(), CuratorNotifyStatus.NOT_ENABLED)
        f.controller.showSupportPhrase("I am here with you.")
        val red = f.vm.state.value
        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), "You can call your curator.")
        f.vm.state.value shouldBe red
    }

    test("blank texts are not shown") {
        val f = Fixture(all)
        f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), "  ")
        f.vm.state.value.offerText shouldBe null
        f.controller.showRedHelp(setOf(ContactRole.CURATOR), null)
        f.controller.showSupportPhrase(" ")
        f.vm.state.value.supportPhrase shouldBe null
    }

    test("UI state never contains phone numbers") {
        val f = Fixture(all)
        val states = buildList {
            add(f.vm.state.value)
            f.controller.showOrangeOffer(setOf(ContactRole.CURATOR), null)
            add(f.vm.state.value)
            f.controller.showRedHelp(ContactRole.entries.toSet(), null)
            f.controller.showCuratorNotNotified()
            f.vm.onFeelsBetter()
            add(f.vm.state.value)
        }
        states.forEach { s -> dummyNumbers.forEach { n -> s.toString() shouldNotContain n } }
    }
})
