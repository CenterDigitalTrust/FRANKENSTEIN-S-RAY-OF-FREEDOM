package app.companion.escalation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Кнопка «Мне лучше» уведомления помощи красного Уровня (18.8). В манифесте `exported="false"`: сюда приходят
 * только явные `PendingIntent` из [HelpNotifier]. Вызывает `HelpController.onFeelsBetter` через
 * [HelpNotifier.onFeelsBetterPressed]: фразы поддержки останавливаются, Кнопки_звонка остаются, уведомление
 * обновляется без кнопки «Мне лучше». Activity отсюда не открывается (ограничение Android 12+ для кнопок уведомлений).
 */
class HelpActionReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun helpNotifier(): HelpNotifier
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (HelpRequests.parse(intent.action, null) != HelpRequest.FeelsBetter) return
        EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java)
            .helpNotifier()
            .onFeelsBetterPressed()
    }
}
