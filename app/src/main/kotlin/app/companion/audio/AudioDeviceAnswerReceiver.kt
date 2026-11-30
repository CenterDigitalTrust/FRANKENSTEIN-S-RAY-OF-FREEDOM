package app.companion.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.companion.core.speech.AudioDeviceAnswers
import app.companion.di.ApplicationScope
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Кнопки уведомления «Это наушники или очки?» (конфликт 8). В манифесте `exported="false"`: сюда приходят
 * только явные `PendingIntent` из [AudioDeviceQuestionNotifier]. Ответ сохраняется через
 * [AudioDeviceAnswers.set], уведомление убирается. Если записать не удалось, устройство остаётся неприватным,
 * и вопрос повторится при следующем подключении.
 *
 * Зависимости берутся через точку входа Hilt: `@AndroidEntryPoint` для приёмника требует вызова абстрактного
 * `super.onReceive`, что Kotlin не позволяет.
 */
class AudioDeviceAnswerReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun answers(): AudioDeviceAnswers
        fun notifier(): AudioDeviceQuestionNotifier

        @ApplicationScope
        fun scope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        val answer = AudioAnswer.parse(
            action = intent.action,
            keyHex = intent.getStringExtra(AudioAnswer.EXTRA_KEY),
            name = intent.getStringExtra(AudioAnswer.EXTRA_NAME),
            answer = intent.getStringExtra(AudioAnswer.EXTRA_ANSWER),
        ) ?: return
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java)
        deps.notifier().cancel(answer.key)
        val pending = goAsync()
        deps.scope().launch {
            try {
                deps.answers().set(answer.key, answer.displayName, answer.answer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ответ не запомнен; вопрос повторится при следующем подключении.
            } finally {
                pending.finish()
            }
        }
    }
}
