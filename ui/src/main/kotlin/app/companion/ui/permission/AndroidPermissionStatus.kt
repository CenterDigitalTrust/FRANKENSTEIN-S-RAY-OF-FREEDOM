package app.companion.ui.permission

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.companion.core.permission.AppPermission

/**
 * Имя разрешения Android для [permission]. Для уведомлений до Android 13 runtime-разрешения нет:
 * их включают только в настройках, поэтому `null`.
 */
fun manifestPermission(permission: AppPermission): String? = when (permission) {
    AppPermission.CAMERA -> Manifest.permission.CAMERA
    AppPermission.MICROPHONE -> Manifest.permission.RECORD_AUDIO
    AppPermission.NOTIFICATIONS ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null
}

/** Страница Companion_App в настройках Android с разрешениями (2.4, 2.6, 2.7). */
fun appPermissionSettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Состояние разрешений на устройстве. Держит только контекст приложения.
 *
 * Android не сообщает заранее, покажет ли он системный диалог, поэтому отказ «больше не спрашивать»
 * запоминается после диалога (по `shouldShowRequestPermissionRationale`, который передаёт экран).
 * Уведомления, выключенные в настройках, тоже можно включить только там.
 */
class AndroidPermissionStatus(context: Context) : PermissionStatusSource {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun snapshot(): PermissionSnapshot {
        val granted = AppPermission.entries.filter(::isGranted).toSet()
        // Выданное в настройках разрешение снова можно запрашивать диалогом, если его потом отзовут.
        granted.filter { prefs.contains(it.name) }.takeIf { it.isNotEmpty() }?.let { stale ->
            prefs.edit().apply { stale.forEach { remove(it.name) } }.apply()
        }
        val permanentlyDenied = AppPermission.entries.filter { it !in granted && !canAsk(it) }.toSet()
        return PermissionSnapshot(granted, permanentlyDenied)
    }

    override fun onDialogResult(permission: AppPermission, granted: Boolean, canAskAgain: Boolean) {
        prefs.edit().putBoolean(permission.name, !granted && !canAskAgain).apply()
    }

    private fun isGranted(permission: AppPermission): Boolean {
        val runtimeGranted = manifestPermission(permission)?.let(::hasPermission) ?: true
        return if (permission == AppPermission.NOTIFICATIONS) {
            runtimeGranted && NotificationManagerCompat.from(app).areNotificationsEnabled()
        } else {
            runtimeGranted
        }
    }

    private fun canAsk(permission: AppPermission): Boolean {
        val name = manifestPermission(permission) ?: return false
        // Разрешение выдано, но уведомления выключены в настройках: диалог не поможет.
        if (hasPermission(name)) return false
        return !prefs.getBoolean(permission.name, false)
    }

    private fun hasPermission(name: String): Boolean =
        ContextCompat.checkSelfPermission(app, name) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val PREFS = "permission_requests"
    }
}
