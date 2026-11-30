package app.companion

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val ANDROID = "http://schemas.android.com/apk/res/android"
private const val TOOLS = "http://schemas.android.com/tools"

private fun parse(path: String): Document = DocumentBuilderFactory.newInstance()
    .apply { isNamespaceAware = true }
    .newDocumentBuilder()
    .parse(File(path))

private fun Document.elements(tag: String): List<Element> {
    val nodes = getElementsByTagName(tag)
    return (0 until nodes.length).map { nodes.item(it) as Element }
}

private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

/** Домены, которые исключаются из копирования целиком (15.2). */
private val ALL_DOMAINS = setOf(
    "root", "file", "database", "sharedpref", "external",
    "device_root", "device_file", "device_database", "device_sharedpref",
)

class ManifestRulesTest : FunSpec({
    val manifest = parse("src/main/AndroidManifest.xml")

    test("manifest requests exactly the permissions of 2.5 and removes RECEIVE_BOOT_COMPLETED") {
        val permissions = manifest.elements("uses-permission")
        permissions.filter { it.getAttributeNS(TOOLS, "node") != "remove" }.map { it.android("name") }
            .shouldContainExactlyInAnyOrder(
                "android.permission.CAMERA",
                "android.permission.RECORD_AUDIO",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_CAMERA",
                "android.permission.FOREGROUND_SERVICE_MICROPHONE",
                "android.permission.INTERNET",
                "android.permission.SCHEDULE_EXACT_ALARM",
            )
        permissions.filter { it.getAttributeNS(TOOLS, "node") == "remove" }.map { it.android("name") }
            .shouldContainExactlyInAnyOrder("android.permission.RECEIVE_BOOT_COMPLETED")
    }

    test("backup is off and both rule files are referenced (15.2)") {
        val app = manifest.elements("application").single()
        app.android("allowBackup") shouldBe "false"
        app.android("fullBackupContent") shouldBe "@xml/backup_rules"
        app.android("dataExtractionRules") shouldBe "@xml/data_extraction_rules"
    }

    test("SensorService is a camera|microphone foreground service that is not exported") {
        val service = manifest.elements("service").single { it.android("name") == "app.companion.sensors.SensorService" }
        service.android("foregroundServiceType") shouldBe "camera|microphone"
        service.android("exported") shouldBe "false"
    }

    test("receivers and the export provider are not exported") {
        val receivers = manifest.elements("receiver")
        receivers.map { it.android("name") }
            .shouldContainExactlyInAnyOrder(
                ".audio.AudioDeviceAnswerReceiver",
                ".escalation.HelpActionReceiver",
                ".reminder.ReminderReceiver",
            )
        receivers.all { it.android("exported") == "false" } shouldBe true
        val provider = manifest.elements("provider").single()
        provider.android("authorities") shouldBe "\${applicationId}.export"
        provider.android("exported") shouldBe "false"
        provider.android("grantUriPermissions") shouldBe "true"
    }

    test("ReminderReceiver listens only to time, time zone and exact alarm permission changes (no BOOT_COMPLETED)") {
        val receiver = manifest.elements("receiver").single { it.android("name") == ".reminder.ReminderReceiver" }
        val actions = receiver.getElementsByTagName("action").let { nodes ->
            (0 until nodes.length).map { (nodes.item(it) as Element).android("name") }
        }
        actions.shouldContainExactlyInAnyOrder(
            "android.intent.action.TIMEZONE_CHANGED",
            "android.intent.action.TIME_SET",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
        // Те же действия разбирает ReminderIntents: каждое из манифеста вызывает replan().
        actions.toSet() shouldBe app.companion.reminder.ReminderIntents.REPLAN_ACTIONS
    }

    test("data extraction rules exclude every domain for cloud backup and device transfer") {
        val rules = parse("src/main/res/xml/data_extraction_rules.xml")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val excluded = rules.elements(section).single().getElementsByTagName("exclude").let { nodes ->
                (0 until nodes.length).map { nodes.item(it) as Element }
            }
            excluded.all { it.getAttribute("path") == "." } shouldBe true
            excluded.map { it.getAttribute("domain") }.toSet() shouldBe ALL_DOMAINS
            rules.elements(section).single().getElementsByTagName("include").length shouldBe 0
        }
    }

    test("full backup rules exclude every domain") {
        val rules = parse("src/main/res/xml/backup_rules.xml")
        val excluded = rules.elements("exclude")
        excluded.all { it.getAttribute("path") == "." } shouldBe true
        excluded.map { it.getAttribute("domain") }.toSet() shouldBe ALL_DOMAINS
        rules.elements("include").size shouldBe 0
    }
})
