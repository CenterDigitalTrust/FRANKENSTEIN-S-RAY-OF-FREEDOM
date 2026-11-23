package app.companion.core.speech

import kotlinx.coroutines.flow.StateFlow

/**
 * Ответы Пользователя «Это наушники или очки?» (конфликт 8). Хранятся только [DeviceKey], имя для показа и ответ;
 * адрес устройства не хранится. Ответы не входят в экспорт.
 */
interface AudioDeviceAnswers {
    val answers: StateFlow<Map<DeviceKey, DeviceAnswer>>

    /** Сохранить ответ из вопроса или из настроек «Аудиоустройства». */
    suspend fun set(key: DeviceKey, displayName: String, answer: DeviceAnswer)

    /** «Забыть устройство»: при следующем подключении вопрос задаётся снова. */
    suspend fun forget(key: DeviceKey)
}
