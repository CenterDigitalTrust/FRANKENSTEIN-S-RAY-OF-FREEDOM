package app.companion.core.session

/** Кнопки Индикатора_датчиков (4.4, 4.7). */
enum class IndicatorAction { PAUSE, RESUME, STOP }

/** Дополнительные статусы в Индикаторе_датчиков. */
enum class IndicatorStatus { CAMERA_UNAVAILABLE, MIC_UNAVAILABLE, BATTERY_ECONOMY }

/** Модель Индикатора_датчиков; текст на Выбранном_языке подставляет платформенный слой. */
data class IndicatorModel(
    /** Состояние «На паузе» (4.7). */
    val paused: Boolean,
    val cameraActive: Boolean,
    val micActive: Boolean,
    /** «Пауза» вне Паузы, «Продолжить» на Паузе (4.7). */
    val primaryAction: IndicatorAction,
    val statuses: Set<IndicatorStatus>,
) {
    /** Кнопки по порядку: основное действие и «Стоп», который доступен всегда (4.4, 4.7). */
    val actions: List<IndicatorAction> get() = listOf(primaryAction, IndicatorAction.STOP)
}

object IndicatorMapper {
    /** Модель для идущей сессии; null, если сессия не идёт и Индикатор не показывается. */
    fun map(state: SessionState, statuses: Set<IndicatorStatus>): IndicatorModel? = when (state) {
        is SessionState.Running -> IndicatorModel(
            paused = false,
            cameraActive = state.camera,
            micActive = state.mic,
            primaryAction = IndicatorAction.PAUSE,
            statuses = statuses,
        )
        is SessionState.Paused -> IndicatorModel(
            paused = true,
            cameraActive = false,
            micActive = false,
            primaryAction = IndicatorAction.RESUME,
            statuses = statuses,
        )
        SessionState.Idle, is SessionState.Ended -> null
    }
}
