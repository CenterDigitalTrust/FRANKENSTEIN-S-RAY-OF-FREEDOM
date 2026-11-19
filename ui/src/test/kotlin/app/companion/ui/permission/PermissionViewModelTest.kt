package app.companion.ui.permission

import app.companion.core.permission.AppPermission
import app.companion.core.permission.AppPermission.CAMERA
import app.companion.core.permission.AppPermission.MICROPHONE
import app.companion.core.permission.AppPermission.NOTIFICATIONS
import app.companion.core.permission.PermissionStep
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class PermissionViewModelTest : FunSpec({

    /** Поддельное устройство: системный диалог меняет [granted] через [onDialogResult]. */
    class FakeDevice(
        var granted: Set<AppPermission> = emptySet(),
        var permanentlyDenied: Set<AppPermission> = emptySet(),
    ) : PermissionStatusSource {
        val results = mutableListOf<Triple<AppPermission, Boolean, Boolean>>()
        override fun snapshot() = PermissionSnapshot(granted, permanentlyDenied)
        override fun onDialogResult(permission: AppPermission, granted: Boolean, canAskAgain: Boolean) {
            results += Triple(permission, granted, canAskAgain)
        }
    }

    fun PermissionViewModel.answer(permission: AppPermission, device: FakeDevice, grant: Boolean) {
        state.value.step shouldBe PermissionStep.Explain(permission)
        onExplained()
        state.value.step shouldBe PermissionStep.SystemDialog(permission)
        if (grant) device.granted += permission
        onSystemDialogResult(permission, grant, canAskAgain = !grant)
    }

    test("all granted: no steps, outcome allows start without a message") {
        val vm = PermissionViewModel(FakeDevice(granted = setOf(CAMERA, MICROPHONE, NOTIFICATIONS)))
        vm.state.value.step.shouldBeNull()
        vm.state.value.outcome!!.allGranted shouldBe true
        var started = 0
        vm.onStart { started++ }
        vm.onStart { started++ }
        started shouldBe 1
    }

    test("explain precedes one system dialog per missing permission, only for missing ones (2.1)") {
        val device = FakeDevice(granted = setOf(MICROPHONE))
        val vm = PermissionViewModel(device)
        vm.answer(CAMERA, device, grant = true)
        vm.answer(NOTIFICATIONS, device, grant = true)
        vm.state.value.step.shouldBeNull()
        vm.state.value.outcome!!.allGranted shouldBe true
        device.results.map { it.first } shouldContainExactly listOf(CAMERA, NOTIFICATIONS)
    }

    test("system dialog launches once and ignores results for another permission") {
        val device = FakeDevice()
        val vm = PermissionViewModel(device)
        vm.onExplained()
        vm.onSystemDialogLaunched()
        vm.state.value.dialogLaunched shouldBe true
        vm.onSystemDialogResult(MICROPHONE, granted = true, canAskAgain = false)
        vm.state.value.step shouldBe PermissionStep.SystemDialog(CAMERA)
        vm.onSystemDialogResult(CAMERA, granted = false, canAskAgain = true)
        vm.state.value.step shouldBe PermissionStep.Explain(MICROPHONE)
        vm.state.value.dialogLaunched shouldBe false
    }

    test("camera denied, microphone granted: microphone-only message, start after closing it (2.2)") {
        val device = FakeDevice()
        val vm = PermissionViewModel(device)
        vm.answer(CAMERA, device, grant = false)
        vm.answer(MICROPHONE, device, grant = true)
        vm.answer(NOTIFICATIONS, device, grant = true)
        val outcome = vm.state.value.outcome!!
        outcome.microphoneOnly shouldBe true
        outcome.cameraOnly shouldBe false
        outcome.allGranted shouldBe false
        var started = false
        vm.onStart { started = true }
        started shouldBe true
    }

    test("microphone denied, camera granted: camera-only message (2.3)") {
        val device = FakeDevice(granted = setOf(NOTIFICATIONS))
        val vm = PermissionViewModel(device)
        vm.answer(CAMERA, device, grant = true)
        vm.answer(MICROPHONE, device, grant = false)
        vm.state.value.outcome!!.cameraOnly shouldBe true
    }

    test("both sensors denied: session impossible, start does nothing (2.4)") {
        val device = FakeDevice(granted = setOf(NOTIFICATIONS))
        val vm = PermissionViewModel(device)
        vm.answer(CAMERA, device, grant = false)
        vm.answer(MICROPHONE, device, grant = false)
        val outcome = vm.state.value.outcome!!
        outcome.noSensors shouldBe true
        outcome.canStart shouldBe false
        var started = false
        vm.onStart { started = true }
        started shouldBe false
    }

    test("notifications denied: session impossible even with both sensors (2.6)") {
        val device = FakeDevice(granted = setOf(CAMERA, MICROPHONE))
        val vm = PermissionViewModel(device)
        vm.answer(NOTIFICATIONS, device, grant = false)
        val outcome = vm.state.value.outcome!!
        outcome.notificationsMissing shouldBe true
        outcome.canStart shouldBe false
    }

    test("permanently denied: explain, open settings, recheck on return (2.7)") {
        val device = FakeDevice(granted = setOf(MICROPHONE, NOTIFICATIONS), permanentlyDenied = setOf(CAMERA))
        val vm = PermissionViewModel(device)
        vm.state.value.step shouldBe PermissionStep.Explain(CAMERA)
        vm.onExplained()
        vm.state.value.step shouldBe PermissionStep.OpenSettings(CAMERA)
        vm.onResumed()
        vm.state.value.step shouldBe PermissionStep.OpenSettings(CAMERA)
        vm.onSettingsOpened()
        vm.state.value.step shouldBe PermissionStep.Recheck
        device.granted += CAMERA
        vm.onResumed()
        vm.state.value.step.shouldBeNull()
        vm.state.value.outcome!!.allGranted shouldBe true
    }

    test("outcome is rechecked on return from settings (2.4, 2.6)") {
        val device = FakeDevice(granted = setOf(CAMERA))
        val vm = PermissionViewModel(device)
        vm.onSkip()
        vm.onSkip()
        vm.state.value.outcome!!.notificationsMissing shouldBe true
        device.granted += NOTIFICATIONS
        vm.onResumed()
        vm.state.value.outcome!!.cameraOnly shouldBe true
    }

    test("not now skips the permission without a system dialog") {
        val device = FakeDevice(granted = setOf(NOTIFICATIONS), permanentlyDenied = setOf(CAMERA))
        val vm = PermissionViewModel(device)
        vm.onExplained()
        vm.onSkip()
        vm.state.value.step shouldBe PermissionStep.Explain(MICROPHONE)
        vm.onSkip()
        vm.state.value.outcome!!.noSensors shouldBe true
        device.results shouldBe emptyList()
    }
})
