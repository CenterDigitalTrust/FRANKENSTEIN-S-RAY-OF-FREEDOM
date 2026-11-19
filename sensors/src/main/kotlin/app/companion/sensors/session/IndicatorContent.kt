package app.companion.sensors.session

import app.companion.core.session.IndicatorAction
import app.companion.core.session.IndicatorModel
import app.companion.core.session.IndicatorStatus

/** Тексты Индикатора_датчиков на Выбранном_языке; подставляет `:app`. */
data class IndicatorStrings(
    val title: String,
    val pausedTitle: String,
    val cameraOn: String,
    val cameraOff: String,
    val micOn: String,
    val micOff: String,
    val cameraUnavailable: String,
    val micUnavailable: String,
    val batteryEconomy: String,
    val pause: String,
    val resume: String,
    val stop: String,
) {
    fun label(action: IndicatorAction): String = when (action) {
        IndicatorAction.PAUSE -> pause
        IndicatorAction.RESUME -> resume
        IndicatorAction.STOP -> stop
    }
}

/** Содержимое уведомления: заголовок, строка состояния датчиков и кнопки по порядку. */
data class IndicatorContent(val title: String, val text: String, val actions: List<IndicatorAction>)

object IndicatorContentBuilder {
    /** Камера и микрофон показываются отдельно (4.3), на Паузе — «На паузе» и «Продолжить» (4.7). */
    fun build(model: IndicatorModel, strings: IndicatorStrings): IndicatorContent {
        val parts = buildList {
            add(if (model.cameraActive) strings.cameraOn else strings.cameraOff)
            add(if (model.micActive) strings.micOn else strings.micOff)
            if (IndicatorStatus.CAMERA_UNAVAILABLE in model.statuses) add(strings.cameraUnavailable)
            if (IndicatorStatus.MIC_UNAVAILABLE in model.statuses) add(strings.micUnavailable)
            if (IndicatorStatus.BATTERY_ECONOMY in model.statuses) add(strings.batteryEconomy)
        }
        return IndicatorContent(
            title = if (model.paused) strings.pausedTitle else strings.title,
            text = parts.joinToString(" · "),
            actions = model.actions,
        )
    }
}
