package app.companion.speech

import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import app.companion.core.model.Language
import app.companion.core.speech.DeviceAlertState
import app.companion.core.speech.PromptChannel
import app.companion.core.speech.PromptNotificationTracker
import app.companion.core.speech.PromptVibration
import app.companion.core.speech.RingerMode
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.test.runTest

private val TITLES = mapOf(
    Language.UK to "Підказка від Супутника",
    Language.RU to "Подсказка от Спутника",
    Language.EN to "A tip from Companion",
)

/** Публикатор с фейковыми уведомлениями, блокировкой, режимом звука и часами. */
private class PublisherHarness(locked: Boolean = false) {
    val sink = FakePromptSink()
    val lock = FakeLockWatch(locked)
    var ringer = RingerMode.NORMAL
    var dnd = false
    var time = 0L
    val publisher = SilentPromptPublisher(
        sink = sink,
        alertState = { DeviceAlertState(lock.lockedNow(), ringer, dnd) },
        lock = lock,
        neutralTitle = { TITLES.getValue(it) },
        now = { time },
    )
}

class SilentPromptPublisherTest : StringSpec({

    "channel follows ringer mode and Do Not Disturb (8.9, 8.10, 8.13)" {
        runTest {
            val h = PublisherHarness()
            h.publisher.show("Сделай паузу.", Language.RU) shouldBe true
            h.ringer = RingerMode.VIBRATE
            h.publisher.show("Позвони другу.", Language.RU) shouldBe true
            h.ringer = RingerMode.SILENT
            h.publisher.show("Выйди на воздух.", Language.RU) shouldBe true
            h.ringer = RingerMode.NORMAL
            h.dnd = true
            h.publisher.show("Выпей воды.", Language.RU) shouldBe true

            h.sink.posted.map { it.spec.channel } shouldContainExactly listOf(
                PromptChannel.PROMPTS,
                PromptChannel.PROMPTS_QUIET,
                PromptChannel.PROMPTS_QUIET,
                PromptChannel.PROMPTS_QUIET,
            )
            h.sink.posted.map { it.spec.sound } shouldContainExactly listOf(true, false, false, false)
            h.sink.posted.map { it.spec.vibration } shouldContainExactly listOf(
                PromptVibration.ON,
                PromptVibration.ON,
                PromptVibration.OFF,
                PromptVibration.BY_DND_POLICY,
            )
            h.sink.posted.all { it.spec.alert } shouldBe true
            h.sink.posted.map { it.id }.toSet() shouldHaveSize 4
            h.sink.posted.all { it.id in PromptNotificationTracker.PROMPT_IDS } shouldBe true
        }
    }

    "unlocked device shows the full text under the neutral title of the selected language" {
        runTest {
            val h = PublisherHarness()
            h.publisher.show("Зроби паузу.", Language.UK) shouldBe true
            val spec = h.sink.posted.single().spec
            spec.title shouldBe "Підказка від Супутника"
            spec.publicTitle shouldBe "Підказка від Супутника"
            spec.text shouldBe "Зроби паузу."
        }
    }

    "locked device gets only the neutral title, and unlock re-posts the full text without a second alert (8.11, 8.14)" {
        runTest {
            val h = PublisherHarness(locked = true)
            h.publisher.show("Сделай паузу.", Language.RU) shouldBe true
            val first = h.sink.posted.single()
            first.spec.text shouldBe null
            first.spec.title shouldBe "Подсказка от Спутника"

            h.time = 5_000
            h.lock.change(locked = false)
            val repost = h.sink.posted.last()
            h.sink.posted shouldHaveSize 2
            repost.id shouldBe first.id
            repost.spec.text shouldBe "Сделай паузу."
            repost.spec.alert shouldBe false
            repost.spec.sound shouldBe false
            repost.spec.vibration shouldBe PromptVibration.OFF
        }
    }

    "screen off hides the text of every active prompt; dismissed prompts are not posted again" {
        runTest {
            val h = PublisherHarness()
            h.publisher.show("Первая.", Language.RU)
            h.publisher.show("Вторая.", Language.RU)
            val (a, b) = h.sink.posted.map { it.id }
            h.time = 5_000
            h.sink.dismiss(a)

            h.lock.change(locked = true)
            val reposts = h.sink.posted.drop(2)
            reposts.map { it.id } shouldContainExactly listOf(b)
            reposts.single().spec.text shouldBe null
            reposts.single().spec.alert shouldBe false

            h.lock.change(locked = false)
            h.sink.posted.last().id shouldBe b
            h.sink.posted.last().spec.text shouldBe "Вторая."
            h.publisher.trackedIds() shouldBe setOf(b)
        }
    }

    "a prompt posted just before locking is hidden even if the system does not list it as active yet" {
        runTest {
            val h = PublisherHarness()
            h.sink.visibleAtOnce = false
            h.publisher.show("Сделай паузу.", Language.RU)
            val id = h.sink.posted.single().id
            h.time = 300
            h.lock.change(locked = true)
            h.sink.posted.last().id shouldBe id
            h.sink.posted.last().spec.text shouldBe null
        }
    }

    "locking while the prompt is being posted re-posts it at once without text" {
        runTest {
            val h = PublisherHarness()
            // Состояние прочитано незаблокированным, но к концу публикации экран уже выключен.
            val publisher = SilentPromptPublisher(
                sink = h.sink,
                alertState = { DeviceAlertState(false, RingerMode.NORMAL, false).also { h.lock.locked = true } },
                lock = h.lock,
                neutralTitle = { TITLES.getValue(it) },
                now = { 0L },
            )
            publisher.show("Сделай паузу.", Language.RU) shouldBe true
            h.sink.posted shouldHaveSize 2
            h.sink.posted[0].spec.text shouldBe "Сделай паузу."
            h.sink.posted[1].id shouldBe h.sink.posted[0].id
            h.sink.posted[1].spec.text shouldBe null
            h.sink.posted[1].spec.alert shouldBe false
        }
    }

    "blocked notifications, a disabled channel or a refused post return false and leave nothing behind (10.13)" {
        runTest {
            val h = PublisherHarness()
            h.sink.enabled = false
            h.publisher.show("Сделай паузу.", Language.RU) shouldBe false

            h.sink.enabled = true
            h.sink.disabledChannels += PromptChannel.PROMPTS
            h.publisher.show("Сделай паузу.", Language.RU) shouldBe false
            // Другой канал не отключён: в режиме вибрации уведомление публикуется.
            h.ringer = RingerMode.VIBRATE
            h.publisher.show("Позвони другу.", Language.RU) shouldBe true
            h.sink.posted.single().spec.channel shouldBe PromptChannel.PROMPTS_QUIET

            val fresh = PublisherHarness()
            fresh.sink.rejectPost = true
            fresh.publisher.show("Сделай паузу.", Language.RU) shouldBe false
            fresh.publisher.trackedIds().shouldBeEmpty()
            fresh.lock.watching shouldBe false
        }
    }

    "lock receivers run while prompts are shown and stop when none is left" {
        runTest {
            val h = PublisherHarness()
            h.lock.watching shouldBe false
            h.publisher.show("Сделай паузу.", Language.RU)
            h.lock.watching shouldBe true
            h.time = 5_000
            h.sink.dismiss(h.sink.posted.single().id)
            h.lock.change(locked = true)
            h.lock.watching shouldBe false
            h.sink.posted shouldHaveSize 1
        }
    }

    "lock state, ringer mode and interruption filter are read like the system reports them" {
        lockedAfter(Intent.ACTION_SCREEN_OFF, keyguardLocked = false, interactive = true) shouldBe true
        lockedAfter(Intent.ACTION_SCREEN_ON, keyguardLocked = true, interactive = true) shouldBe true
        lockedAfter(Intent.ACTION_SCREEN_ON, keyguardLocked = false, interactive = true) shouldBe false
        lockedAfter(Intent.ACTION_USER_PRESENT, keyguardLocked = false, interactive = true) shouldBe false
        isLocked(keyguardLocked = false, interactive = false) shouldBe true

        ringerModeOf(AudioManager.RINGER_MODE_NORMAL) shouldBe RingerMode.NORMAL
        ringerModeOf(AudioManager.RINGER_MODE_VIBRATE) shouldBe RingerMode.VIBRATE
        ringerModeOf(AudioManager.RINGER_MODE_SILENT) shouldBe RingerMode.SILENT

        dndActiveOf(NotificationManager.INTERRUPTION_FILTER_ALL) shouldBe false
        dndActiveOf(NotificationManager.INTERRUPTION_FILTER_PRIORITY) shouldBe true
        dndActiveOf(NotificationManager.INTERRUPTION_FILTER_ALARMS) shouldBe true
        dndActiveOf(NotificationManager.INTERRUPTION_FILTER_NONE) shouldBe true
    }

    "prompt vibration stays within 200-500 ms" {
        (PROMPT_VIBRATION_MS in 200L..500L) shouldBe true
        PromptChannels.id(PromptChannel.PROMPTS) shouldNotBe PromptChannels.id(PromptChannel.PROMPTS_QUIET)
    }
})
