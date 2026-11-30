package app.companion.ui.audio

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.OutputDevice
import app.companion.ui.R

/**
 * Показывает первый вопрос из [AudioDeviceQuestions.pending] диалогом, пока Activity на переднем плане:
 * `collectAsStateWithLifecycle` не обновляет состояние в фоне, там вопрос остаётся уведомлением (конфликт 8).
 */
@Composable
fun AudioDeviceQuestionHost(questions: AudioDeviceQuestions) {
    val pending by questions.pending.collectAsStateWithLifecycle()
    val device = pending.firstOrNull() ?: return
    AudioDeviceQuestionDialog(
        device = device,
        onAnswer = { answer -> questions.answer(device.key, answer) },
        onDismiss = { questions.dismiss(device.key) },
    )
}

/**
 * «„{имя устройства}“: это наушники или очки?» с кнопками «Да, наушники или очки» и «Нет, колонка или другое».
 * Закрытие без ответа оставляет устройство неприватным: Подсказки для него приходят Тихим_уведомлением_подсказки.
 */
@Composable
fun AudioDeviceQuestionDialog(device: OutputDevice, onAnswer: (DeviceAnswer) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.audio_question_title, audioDeviceName(device.displayName))) },
        text = { Text(stringResource(R.string.audio_question_body)) },
        confirmButton = {
            TextButton(onClick = { onAnswer(DeviceAnswer.PRIVATE) }) {
                Text(stringResource(R.string.audio_answer_private))
            }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(DeviceAnswer.NOT_PRIVATE) }) {
                Text(stringResource(R.string.audio_answer_not_private))
            }
        },
    )
}

/** Имя устройства для показа; пустое имя заменяется нейтральным «Аудиоустройство». Адрес не показывается. */
@Composable
fun audioDeviceName(displayName: String): String =
    displayName.trim().ifEmpty { stringResource(R.string.audio_device_unnamed) }
