package app.companion.core.permission

import app.companion.core.permission.AppPermission.CAMERA
import app.companion.core.permission.AppPermission.MICROPHONE
import app.companion.core.permission.AppPermission.NOTIFICATIONS
import app.companion.core.permission.PermissionStep.Explain
import app.companion.core.permission.PermissionStep.OpenSettings
import app.companion.core.permission.PermissionStep.Recheck
import app.companion.core.permission.PermissionStep.SystemDialog
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class PermissionPlannerTest : StringSpec({
    "nothing granted: explanation before each system dialog, one dialog per permission (2.1)" {
        PermissionPlanner.plan(emptySet(), emptySet()) shouldBe listOf(
            Explain(CAMERA), SystemDialog(CAMERA),
            Explain(MICROPHONE), SystemDialog(MICROPHONE),
            Explain(NOTIFICATIONS), SystemDialog(NOTIFICATIONS),
        )
    }

    "all granted: empty plan (2.1)" {
        PermissionPlanner.plan(AppPermission.entries.toSet(), emptySet()).shouldBeEmpty()
    }

    "only not-granted permissions are requested (2.1)" {
        PermissionPlanner.plan(setOf(CAMERA, NOTIFICATIONS), emptySet()) shouldBe
            listOf(Explain(MICROPHONE), SystemDialog(MICROPHONE))
    }

    "permanently denied: settings page instead of dialog, then recheck (2.7)" {
        PermissionPlanner.plan(setOf(NOTIFICATIONS), setOf(CAMERA)) shouldBe listOf(
            Explain(CAMERA), OpenSettings(CAMERA), Recheck,
            Explain(MICROPHONE), SystemDialog(MICROPHONE),
        )
    }

    "granted wins over a stale permanently-denied mark" {
        PermissionPlanner.plan(setOf(CAMERA, MICROPHONE, NOTIFICATIONS), setOf(MICROPHONE)).shouldBeEmpty()
    }
})
