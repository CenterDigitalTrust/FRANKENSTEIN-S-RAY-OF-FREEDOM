package app.companion.ui.audio

import app.companion.core.speech.AudioDeviceAnswers
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Вопросы «„{имя устройства}“: это наушники или очки?» для диалога на переднем плане (конфликт 8, 8.3).
 *
 * Живёт столько же, сколько процесс: `:app` создаёт один экземпляр поверх `DataStoreAudioDeviceAnswers`.
 * Когда `PrivateAudioRoute` вызывает `onDeviceQuestion(device)`, `:app` показывает уведомление
 * `AudioDeviceQuestionNotifier` и вызывает [ask]. Диалог `AudioDeviceQuestionHost` в корне навигации
 * показывает первый вопрос из [pending], пока Activity на экране.
 *
 * Вопрос уходит из [pending], когда:
 * - Пользователь ответил в диалоге ([answer]); ответ сохраняется в [answers];
 * - Пользователь закрыл диалог без ответа ([dismiss]); вопрос повторится при следующем подключении;
 * - ответ пришёл другим путём, например кнопкой уведомления: [answers] получил ответ для этого ключа;
 * - `:app` убрал вопрос сам ([dismiss]), например при отключении устройства.
 *
 * [onClosed] получает ключ после ответа или закрытия в диалоге: `:app` убирает уведомление с тем же вопросом.
 * Пока ответа нет, устройство не считается Приватным_аудиовыводом, поэтому ошибка записи безопасна:
 * ответ не запомнен, и вопрос задаётся снова при следующем подключении.
 */
class AudioDeviceQuestions(
    private val answers: AudioDeviceAnswers,
    private val scope: CoroutineScope,
    private val onClosed: (DeviceKey) -> Unit = {},
) {
    private val queue = MutableStateFlow<List<OutputDevice>>(emptyList())

    /** Вопросы без ответа в порядке поступления; одно устройство встречается один раз. */
    val pending: StateFlow<List<OutputDevice>> = queue.asStateFlow()

    init {
        scope.launch {
            answers.answers.collect { known -> queue.update { list -> list.filter { it.key !in known } } }
        }
    }

    /** Новый вопрос. Устройство с уже сохранённым ответом или уже ожидающее вопроса не добавляется. */
    fun ask(device: OutputDevice) {
        if (device.key in answers.answers.value) return
        queue.update { list -> if (list.any { it.key == device.key }) list else list + device }
    }

    /** Ответ из диалога: «Да, наушники или очки» или «Нет, колонка или другое». */
    fun answer(key: DeviceKey, answer: DeviceAnswer) {
        val device = queue.value.firstOrNull { it.key == key } ?: return
        remove(key)
        onClosedSafely(key)
        scope.launch {
            try {
                answers.set(key, device.displayName, answer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ответ не запомнен; устройство остаётся неприватным, вопрос повторится при следующем подключении.
            }
        }
    }

    /** Вопрос закрыт без ответа: устройство остаётся неприватным до ответа при следующем подключении. */
    fun dismiss(key: DeviceKey) {
        if (queue.value.none { it.key == key }) return
        remove(key)
        onClosedSafely(key)
    }

    private fun remove(key: DeviceKey) = queue.update { list -> list.filter { it.key != key } }

    private fun onClosedSafely(key: DeviceKey) {
        try {
            onClosed(key)
        } catch (e: Exception) {
            // Уведомление могло уже исчезнуть; на ответ это не влияет.
        }
    }
}
