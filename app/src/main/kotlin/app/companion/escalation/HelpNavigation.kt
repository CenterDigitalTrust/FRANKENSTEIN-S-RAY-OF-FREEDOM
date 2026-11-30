package app.companion.escalation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Запросы открыть экран помощи красного Уровня (конфликт 5). `MainActivity` слушает их и открывает маршрут
 * `help`, только когда она на переднем плане. Без слушателя запрос пропадает: из фона Activity не запускается,
 * Пользователь видит heads-up уведомление с Кнопками_звонка.
 */
class HelpNavigation {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val requests: SharedFlow<Unit> = events.asSharedFlow()

    fun requestHelpScreen() {
        events.tryEmit(Unit)
    }
}
