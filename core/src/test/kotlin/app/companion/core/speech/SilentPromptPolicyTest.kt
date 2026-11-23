package app.companion.core.speech

import app.companion.core.gen.LockEvent
import app.companion.core.gen.deviceAlertState
import app.companion.core.gen.lockEvents
import app.companion.core.lang.realPacks
import app.companion.core.model.Language
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.next

private const val TITLE = "Подсказка от Спутника"
private const val TEXT = "Похоже, сейчас непросто. Сделай паузу."

private fun state(locked: Boolean = false, ringer: RingerMode = RingerMode.NORMAL, dnd: Boolean = false) =
    DeviceAlertState(locked, ringer, dnd)

class SilentPromptPolicyTest : StringSpec({

    "channel, sound and vibration for every ringer mode with and without Do Not Disturb (8.9, 8.10, 8.13)" {
        data class Row(val ringer: RingerMode, val dnd: Boolean, val channel: PromptChannel, val sound: Boolean, val vibration: PromptVibration)
        val table = listOf(
            Row(RingerMode.NORMAL, false, PromptChannel.PROMPTS, true, PromptVibration.ON),
            Row(RingerMode.VIBRATE, false, PromptChannel.PROMPTS_QUIET, false, PromptVibration.ON),
            Row(RingerMode.SILENT, false, PromptChannel.PROMPTS_QUIET, false, PromptVibration.OFF),
            Row(RingerMode.NORMAL, true, PromptChannel.PROMPTS_QUIET, false, PromptVibration.BY_DND_POLICY),
            Row(RingerMode.VIBRATE, true, PromptChannel.PROMPTS_QUIET, false, PromptVibration.BY_DND_POLICY),
            Row(RingerMode.SILENT, true, PromptChannel.PROMPTS_QUIET, false, PromptVibration.OFF),
        )
        for (r in table) for (locked in listOf(false, true)) {
            val spec = SilentPromptPolicy.spec(TEXT, TITLE, state(locked, r.ringer, r.dnd), alert = true)
            spec.channel shouldBe r.channel
            spec.sound shouldBe r.sound
            spec.vibration shouldBe r.vibration
            spec.alert shouldBe true
        }
    }

    "locked: neutral title and public version without text; unlocked: full text (8.9, 8.11)" {
        val locked = SilentPromptPolicy.spec(TEXT, TITLE, state(locked = true), alert = true)
        locked.title shouldBe TITLE
        locked.publicTitle shouldBe TITLE
        locked.text shouldBe null
        val unlocked = SilentPromptPolicy.spec(TEXT, TITLE, state(locked = false), alert = true)
        unlocked.title shouldBe TITLE
        unlocked.publicTitle shouldBe TITLE
        unlocked.text shouldBe TEXT
    }

    "re-post without alert: same channel, no sound, no vibration in any state" {
        repeat(100) {
            val s = Arb.deviceAlertState().next()
            val spec = SilentPromptPolicy.spec(TEXT, TITLE, s, alert = false)
            spec.alert shouldBe false
            spec.sound shouldBe false
            spec.vibration shouldBe PromptVibration.OFF
            spec.channel shouldBe SilentPromptPolicy.spec(TEXT, TITLE, s, alert = true).channel
        }
    }

    "spec and effects do not print the prompt text" {
        val spec = SilentPromptPolicy.spec(TEXT, TITLE, state(), alert = true)
        spec.toString() shouldNotContain "паузу"
        NotifyEffect(2200, spec).toString() shouldNotContain "паузу"
    }

    "neutral title comes from the language pack of the selected language" {
        val packs = realPacks()
        SilentPromptPolicy.neutralTitle(packs.getValue(Language.RU)) shouldBe "Подсказка от Спутника"
        SilentPromptPolicy.neutralTitle(packs.getValue(Language.UK)) shouldBe "Підказка від Супутника"
        SilentPromptPolicy.neutralTitle(packs.getValue(Language.EN)) shouldBe "A tip from Companion"
    }
})

class PromptNotificationTrackerTest : StringSpec({

    "onPost: new id per prompt, alert, text only when unlocked (8.9, 8.11)" {
        val t = PromptNotificationTracker({ TITLE })
        val a = t.onPost("Текст один.", state(locked = false))
        val b = t.onPost("Текст два.", state(locked = true, ringer = RingerMode.VIBRATE))
        (a.id != b.id) shouldBe true
        a.spec.alert shouldBe true
        b.spec.alert shouldBe true
        a.spec.text shouldBe "Текст один."
        b.spec.text shouldBe null
        b.spec.title shouldBe TITLE
        b.spec.channel shouldBe PromptChannel.PROMPTS_QUIET
        t.trackedIds() shouldBe setOf(a.id, b.id)
    }

    "lock re-posts every active prompt without text, unlock restores full text, both without alert (8.11, 8.14)" {
        val t = PromptNotificationTracker({ TITLE })
        val a = t.onPost("Текст один.", state())
        val b = t.onPost("Текст два.", state())
        val c = t.onPost("Текст три.", state())
        val active = setOf(a.id, b.id, c.id)

        val locked = t.onLockChanged(state(locked = true), active)
        locked.map { it.id } shouldContainExactly listOf(a.id, b.id, c.id)
        locked.forEach {
            it.spec.text shouldBe null
            it.spec.title shouldBe TITLE
            it.spec.alert shouldBe false
            it.spec.sound shouldBe false
        }

        val unlocked = t.onLockChanged(state(locked = false), active)
        unlocked.map { it.id to it.spec.text } shouldContainExactly
            listOf(a.id to "Текст один.", b.id to "Текст два.", c.id to "Текст три.")
        unlocked.forEach { it.spec.alert shouldBe false }
    }

    "screen off counts as locked: no text even if the keyguard is not yet engaged (conflict 9)" {
        val t = PromptNotificationTracker({ TITLE })
        val a = t.onPost(TEXT, state(locked = false))
        // LockStateMonitor: locked = isKeyguardLocked() || !isInteractive(); после ACTION_SCREEN_OFF locked = true.
        val off = t.onLockChanged(state(locked = true, ringer = RingerMode.SILENT), setOf(a.id)).single()
        off.id shouldBe a.id
        off.spec.text shouldBe null
        off.spec.vibration shouldBe PromptVibration.OFF
    }

    "dismissed notifications are not re-posted, also not after a later unlock" {
        val t = PromptNotificationTracker({ TITLE })
        val a = t.onPost("Текст один.", state())
        val b = t.onPost("Текст два.", state())
        t.onLockChanged(state(locked = true), setOf(a.id, b.id)).map { it.id } shouldContainExactly listOf(a.id, b.id)
        // Пользователь закрыл a на экране блокировки.
        t.onLockChanged(state(locked = false), setOf(b.id)).map { it.id to it.spec.text } shouldContainExactly
            listOf(b.id to "Текст два.")
        t.trackedIds() shouldBe setOf(b.id)
        // Все закрыты: перепубликаций нет.
        t.onLockChanged(state(locked = true), emptySet()).shouldBeEmpty()
        t.onLockChanged(state(locked = false), setOf(a.id, b.id)).shouldBeEmpty()
    }

    "active ids without a text in memory (process restarted) stay untouched (ОД6)" {
        val t = PromptNotificationTracker({ TITLE })
        t.onLockChanged(state(locked = false), setOf(2200, 2201)).shouldBeEmpty()
    }

    "ids stay in the prompt range and wrap around; the title follows the current language" {
        var title = TITLE
        val t = PromptNotificationTracker({ title }, ids = 10..12)
        val ids = List(5) { t.onPost("Текст $it.", state()).id }
        ids shouldContainExactly listOf(10, 11, 12, 10, 11)
        PromptNotificationTracker.PROMPT_IDS.contains(1001) shouldBe false
        title = "A tip from Companion"
        t.onLockChanged(state(locked = true), setOf(10, 11, 12)).forEach { it.spec.title shouldBe "A tip from Companion" }
        t.onLockChanged(state(locked = false), setOf(10)).single().spec.text shouldBe "Текст 3."
    }

    "generators: all ringer × DND × lock combinations and all lock event kinds occur" {
        val states = List(500) { Arb.deviceAlertState().next() }.toSet()
        states.size shouldBe 12
        val events = List(100) { Arb.lockEvents().next() }
        events.all { it.size in 1..30 } shouldBe true
        val kinds = events.flatten().map { it::class }.toSet()
        kinds shouldBe setOf(
            LockEvent.Post::class, LockEvent.Lock::class, LockEvent.ScreenOff::class,
            LockEvent.Unlock::class, LockEvent.Dismiss::class,
        )
    }
})
