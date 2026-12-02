package app.companion.sensors

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import app.companion.core.session.IndicatorAction
import app.companion.core.session.IndicatorModel
import app.companion.core.session.Sensor
import app.companion.sensors.session.IndicatorContentBuilder
import app.companion.sensors.session.IndicatorPort

/**
 * Индикатор_датчиков: постоянное уведомление сервиса переднего плана из [IndicatorModel].
 * Кнопки «Пауза»/«Продолжить» и «Стоп» — `PendingIntent` прямо в сервис, без открытия приложения (4.4).
 * С API 34 уведомление можно смахнуть: `deleteIntent` ведёт в [ServiceActions.INDICATOR_DISMISSED],
 * и сессия завершается (4.10, конфликт 4).
 */
class SensorIndicator(
    private val service: Service,
    private val dependencies: SensorServiceDependencies,
) : IndicatorPort {

    private val manager = service.getSystemService(NotificationManager::class.java)

    override fun show(model: IndicatorModel, sensors: Set<Sensor>): Boolean {
        if (!canNotify()) return false
        val shown = try {
            service.startForeground(NOTIFICATION_ID, build(model), foregroundTypes(sensors))
            true
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException, SecurityException: сессия не начинается (4.9).
            false
        }
        if (shown) dependencies.onIndicator(model)
        return shown
    }

    override fun update(model: IndicatorModel) {
        manager.notify(NOTIFICATION_ID, build(model))
        dependencies.onIndicator(model)
    }

    override fun remove() {
        service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        manager.cancel(NOTIFICATION_ID)
        dependencies.onIndicator(null)
    }

    private fun canNotify(): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(dependencies.indicatorChannelId) ?: return false
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun build(model: IndicatorModel): Notification {
        val content = IndicatorContentBuilder.build(model, dependencies.indicatorStrings())
        val icon = Icon.createWithResource(service, dependencies.indicatorSmallIcon)
        val builder = Notification.Builder(service, dependencies.indicatorChannelId)
            .setSmallIcon(dependencies.indicatorSmallIcon)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setDeleteIntent(pending(ServiceActions.INDICATOR_DISMISSED))
        // На API 30 система показывает уведомление сервиса сразу; отсрочка появилась только в API 31.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        dependencies.contentIntent(service)?.let(builder::setContentIntent)
        content.actions.forEach { action ->
            builder.addAction(Notification.Action.Builder(icon, dependencies.indicatorStrings().label(action), pending(action.intentAction)).build())
        }
        return builder.build()
    }

    private fun pending(action: String): PendingIntent = PendingIntent.getService(
        service,
        action.hashCode(),
        Intent(service, SensorService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private val IndicatorAction.intentAction: String
        get() = when (this) {
            IndicatorAction.PAUSE -> ServiceActions.PAUSE
            IndicatorAction.RESUME -> ServiceActions.RESUME
            IndicatorAction.STOP -> ServiceActions.STOP
        }

    companion object {
        const val NOTIFICATION_ID = 1001

        /** Типы сервиса переднего плана только для датчиков, которые будут включены. */
        fun foregroundTypes(sensors: Set<Sensor>): Int {
            var types = 0
            if (Sensor.CAMERA in sensors) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (Sensor.MIC in sensors) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            return types
        }
    }
}
