package app.companion.demo

import android.content.Context
import app.companion.sensors.SensorServiceDependencies
import app.companion.sensors.session.RiskInput
import app.companion.sensors.session.riskInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch

/**
 * Передаёт демо-набор Признаков в тот же путь, что и Активная_сессия (задача 29.1, только debug):
 * окно Признаков [SensorServiceDependencies.signWindow] и Risk_Agent из [SensorServiceDependencies.riskAgent]
 * на `PrivatePromptOutput` (`riskInput` из `:sensors`, как в `SensorService`). Поэтому Подсказка звучит только
 * в Приватный_аудиовывод или приходит Тихим_уведомлением_подсказки (8.1, 8.3), действуют ограничения
 * 10.5, 10.6 и 10.10, оранжевый Уровень предлагает связаться с Куратором (18.3), а красный открывает
 * экран помощи через Escalation_Manager (10.3, 18.4).
 *
 * Сессия не нужна: Risk_Agent вызывается напрямую через `onSigns`. Если Активная_сессия идёт, срабатывание
 * попадает в её Запись_сессии; без сессии `SessionRecorder` событие игнорирует, а Повестка_вечера получает
 * его как обычное срабатывание. Перед набором окно очищается, чтобы прежние Признаки (в том числе от
 * предыдущей кнопки) не меняли выбранный Сценарий. Автоматического уведомления Куратора нет
 * (`NoOpCuratorNotifier`), поэтому демо ничего никому не отправляет.
 *
 * Окно Признаков и маршрут речи используются на главном потоке, как в `SensorService`.
 */
object DemoSender {
    /** Отдельный Risk_Agent панели на том же приватном выводе; строится при первом нажатии. */
    private var input: RiskInput? = null

    fun send(context: Context, case: DemoCase) {
        val deps = SensorServiceDependencies.get()
        // Каналы Тихих_уведомлений_подсказки могут ещё не существовать, если сессия не начиналась.
        deps.ensurePromptChannels(context)
        val risk = input ?: deps.riskInput(deps.clock, deps::riskAgent).also { input = it }
        deps.applicationScope.launch(context.mainExecutor.asCoroutineDispatcher()) {
            try {
                deps.signWindow.clear()
                risk.onSigns(deps.signWindow.add(case.signs))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Сбой демо не роняет приложение; подробности не пишутся (6.12).
            }
        }
    }
}
