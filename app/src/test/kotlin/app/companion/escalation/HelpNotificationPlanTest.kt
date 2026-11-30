package app.companion.escalation

import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifyStatus
import app.companion.escalation.HelpNoticeAction.Call
import app.companion.escalation.HelpNoticeAction.FeelsBetter
import app.companion.ui.help.HelpController
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

private val ALL = ContactRole.entries.toSet()

class HelpNoticeTest : FunSpec({
    test("orange notice has only the curator button and the offer text when present (18.3)") {
        val help = HelpController()
        help.showOrangeOffer(setOf(ContactRole.CURATOR), "Можно связаться с куратором.")
        HelpNotice.of(help.state.value) shouldBe HelpNotice(
            level = HelpNoticeLevel.ORANGE,
            actions = listOf(Call(ContactRole.CURATOR)),
            offerText = "Можно связаться с куратором.",
            curatorNotNotified = false,
        )
        help.showOrangeOffer(setOf(ContactRole.CURATOR), null)
        HelpNotice.of(help.state.value)?.offerText shouldBe null
    }

    test("red notice with two call buttons also offers 'I feel better'") {
        val help = HelpController()
        help.showRedHelp(setOf(ContactRole.EMERGENCY, ContactRole.HELPLINE), CuratorNotifyStatus.NOT_ENABLED)
        HelpNotice.of(help.state.value)?.actions shouldBe
            listOf(Call(ContactRole.HELPLINE), Call(ContactRole.EMERGENCY), FeelsBetter)
    }

    test("red notice with four call buttons keeps three calls in screen order and leaves the rest to the help screen") {
        val help = HelpController()
        help.showRedHelp(ALL, CuratorNotifyStatus.NOT_ENABLED)
        HelpNotice.of(help.state.value)?.actions shouldBe
            listOf(Call(ContactRole.CURATOR), Call(ContactRole.TRUSTED_PERSON), Call(ContactRole.EMERGENCY))
    }

    test("'I feel better' disappears after it is pressed; 'curator not notified' is carried (18.6)") {
        val help = HelpController()
        help.showRedHelp(setOf(ContactRole.EMERGENCY), null)
        help.onFeelsBetter()
        help.showCuratorNotNotified()
        HelpNotice.of(help.state.value) shouldBe HelpNotice(
            level = HelpNoticeLevel.RED,
            actions = listOf(Call(ContactRole.EMERGENCY)),
            offerText = null,
            curatorNotNotified = true,
        )
    }

    test("no notice without escalation") {
        HelpNotice.of(HelpController().state.value) shouldBe null
    }
})

class HelpNotificationPlannerTest : FunSpec({
    test("second orange call with text updates the same notification without a new alert") {
        val help = HelpController()
        val planner = HelpNotificationPlanner()
        help.showOrangeOffer(setOf(ContactRole.CURATOR), null)
        val first = planner.onOrange(help.state.value, nowMillis = 1_000)
        first.shouldBeInstanceOf<HelpNotificationStep.Post>()
        first.fresh shouldBe true
        first.id shouldBe HelpNotificationPlanner.ORANGE_ID

        help.showOrangeOffer(setOf(ContactRole.CURATOR), "Можно связаться с куратором.")
        val second = planner.onOrange(help.state.value, nowMillis = 6_000)
        second.shouldBeInstanceOf<HelpNotificationStep.Post>()
        second.fresh shouldBe false
        second.id shouldBe first.id
        second.notice.offerText shouldBe "Можно связаться с куратором."
        second.openScreen shouldBe false
    }

    test("a later orange episode is a new notification") {
        val help = HelpController()
        val planner = HelpNotificationPlanner(orangeUpdateWindowMillis = 60_000)
        help.showOrangeOffer(setOf(ContactRole.CURATOR), null)
        planner.onOrange(help.state.value, nowMillis = 0)
        help.showOrangeOffer(setOf(ContactRole.CURATOR), "Текст.")
        (planner.onOrange(help.state.value, nowMillis = 61_000) as HelpNotificationStep.Post).fresh shouldBe true

        help.showOrangeOffer(setOf(ContactRole.CURATOR), "Текст.")
        (planner.onOrange(help.state.value, nowMillis = 62_000) as HelpNotificationStep.Post).fresh shouldBe true
    }

    test("red is a new alerting notification that opens the help screen") {
        val help = HelpController()
        val planner = HelpNotificationPlanner()
        help.showRedHelp(ALL, CuratorNotifyStatus.NOT_ENABLED)
        planner.onRed(help.state.value, nowMillis = 0) shouldBe HelpNotificationStep.Post(
            id = HelpNotificationPlanner.RED_ID,
            notice = HelpNotice.of(help.state.value)!!,
            fresh = true,
            openScreen = true,
        )
    }

    test("orange offer while red help is open changes nothing") {
        val help = HelpController()
        val planner = HelpNotificationPlanner()
        help.showRedHelp(ALL, null)
        planner.onRed(help.state.value, nowMillis = 0)
        help.showOrangeOffer(setOf(ContactRole.CURATOR), "Текст.")
        planner.onOrange(help.state.value, nowMillis = 1_000) shouldBe HelpNotificationStep.Keep
    }

    test("support phrases are not published; 'I feel better' updates silently; closing clears") {
        val help = HelpController()
        val planner = HelpNotificationPlanner()
        help.showRedHelp(setOf(ContactRole.EMERGENCY), CuratorNotifyStatus.NOT_ENABLED)
        planner.onRed(help.state.value, nowMillis = 0)

        help.showSupportPhrase("Ты не один.")
        planner.onState(help.state.value) shouldBe HelpNotificationStep.Keep

        help.onFeelsBetter()
        val update = planner.onState(help.state.value)
        update.shouldBeInstanceOf<HelpNotificationStep.Post>()
        update.fresh shouldBe false
        update.id shouldBe HelpNotificationPlanner.RED_ID
        update.notice.actions shouldBe listOf(Call(ContactRole.EMERGENCY))

        help.close()
        planner.onState(help.state.value) shouldBe HelpNotificationStep.Clear
        planner.onState(help.state.value) shouldBe HelpNotificationStep.Keep
    }

    test("state changes never start an episode on their own") {
        val help = HelpController()
        help.showRedHelp(ALL, null)
        HelpNotificationPlanner().onState(help.state.value) shouldBe HelpNotificationStep.Keep
    }
})

class HelpRequestsTest : FunSpec({
    test("notification actions are parsed; unknown actions and roles are ignored") {
        HelpRequests.parse(HelpRequests.ACTION_OPEN, null) shouldBe HelpRequest.Open
        HelpRequests.parse(HelpRequests.ACTION_FEELS_BETTER, null) shouldBe HelpRequest.FeelsBetter
        HelpRequests.parse(HelpRequests.ACTION_CALL, "EMERGENCY") shouldBe HelpRequest.Call(ContactRole.EMERGENCY)
        HelpRequests.parse(HelpRequests.ACTION_CALL, "+380000000") shouldBe null
        HelpRequests.parse(HelpRequests.ACTION_CALL, null) shouldBe null
        HelpRequests.parse("android.intent.action.MAIN", null) shouldBe null
        HelpRequests.parse(null, null) shouldBe null
    }

    test("every button has its own request code") {
        val requests = listOf(HelpRequest.Open, HelpRequest.FeelsBetter) + ContactRole.entries.map { HelpRequest.Call(it) }
        requests.map(HelpRequests::requestCode).toSet().size shouldBe requests.size
    }
})
