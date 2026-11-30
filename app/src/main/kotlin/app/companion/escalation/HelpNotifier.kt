package app.companion.escalation

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.SystemClock
import app.companion.MainActivity
import app.companion.R
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifyStatus
import app.companion.core.escalation.HelpUi
import app.companion.core.model.Language
import app.companion.notifications.AppChannels
import app.companion.notifications.localized
import app.companion.ui.help.HelpController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import app.companion.ui.R as UiR

/**
 * [HelpUi] для `EscalationManager`: передаёт каждый вызов общему [HelpController] (его же показывает
 * `HelpScreen` через `HelpViewModel`) и показывает уведомления помощи (конфликт 5).
 *
 * - Красный Уровень (18.4): уведомление в канале [AppChannels.HELP] с `IMPORTANCE_HIGH` (heads-up) с Кнопками_звонка
 *   и «Мне лучше»; если приложение на переднем плане, сразу открывается `HelpScreen` через [HelpNavigation].
 *   `USE_FULL_SCREEN_INTENT` не используется: его нет в перечне 2.5.
 * - Оранжевый Уровень (18.3): уведомление с Кнопкой_звонка «Куратор» и `offerText`, если предложение связаться
 *   не прозвучало голосом. Повторный вызов с текстом обновляет то же уведомление без нового сигнала.
 * - Фразы поддержки уведомлениями не публикуются: только текст на экране помощи (18.14, Д10).
 *
 * Кнопки содержат только роли; номер подставляет `AndroidCallLauncher` в момент нажатия (18.10). Кнопка_звонка —
 * явный `PendingIntent` на `MainActivity`: из приёмника, запущенного кнопкой уведомления, Android 12+ не даёт
 * открыть Activity. `MainActivity` открывает экран помощи и вызывает `HelpController.onCall`, поэтому
 * нажатие записывается, а номер набирает `EscalationManager` (`ACTION_DIAL`). «Мне лучше» — явный `PendingIntent`
 * на [HelpActionReceiver] (`exported="false"`). Все `PendingIntent` с `FLAG_IMMUTABLE`.
 *
 * Что показать, решает [HelpNotificationPlanner]. Изменения состояния не из `EscalationManager` («Мне лучше»
 * на экране, закрытие экрана) приходят из [HelpController.state] и обновляют или убирают уведомление.
 */
class HelpNotifier(
    context: Context,
    private val controller: HelpController,
    private val navigation: HelpNavigation,
    private val language: () -> Language,
    scope: CoroutineScope,
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
) : HelpUi {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(NotificationManager::class.java)
    private val planner = HelpNotificationPlanner()
    private val lock = Any()

    init {
        // Берётся текущее состояние, а не пришедшее значение: оно могло устареть, пока ждало блокировку.
        scope.launch { controller.state.collect { decide { planner.onState(controller.state.value) } } }
    }

    override fun showOrangeOffer(buttons: Set<ContactRole>, offerText: String?) = decide {
        controller.showOrangeOffer(buttons, offerText)
        planner.onOrange(controller.state.value, elapsedMillis())
    }

    override fun showRedHelp(buttons: Set<ContactRole>, curatorStatus: CuratorNotifyStatus?) = decide {
        controller.showRedHelp(buttons, curatorStatus)
        planner.onRed(controller.state.value, elapsedMillis())
    }

    /** Только экран помощи: фраза поддержки не публикуется уведомлением (18.14). */
    override fun showSupportPhrase(text: String) = controller.showSupportPhrase(text)

    override fun showCuratorNotNotified() = decide {
        controller.showCuratorNotNotified()
        planner.onState(controller.state.value)
    }

    /**
     * «Мне лучше» из уведомления. Если эскалации уже нет (процесс перезапускался, экран закрыт),
     * уведомление устарело и убирается.
     */
    fun onFeelsBetterPressed() {
        controller.onFeelsBetter()
        if (HelpNotice.of(controller.state.value) == null) synchronized(lock) { cancelAll() }
    }

    override val userFeelsBetter: Flow<Unit> get() = controller.userFeelsBetter
    override val dialedRoles: Flow<ContactRole> get() = controller.dialedRoles

    /** Вызов контроллера и решение под одной блокировкой, чтобы слушатель состояния не вклинился между ними. */
    private fun decide(step: () -> HelpNotificationStep) {
        synchronized(lock) { render(step()) }
    }

    private fun render(step: HelpNotificationStep) {
        when (step) {
            HelpNotificationStep.Keep -> Unit
            HelpNotificationStep.Clear -> cancelAll()
            is HelpNotificationStep.Post -> {
                // Новый эпизод: прежнее уведомление убирается, чтобы новое прозвучало при setOnlyAlertOnce.
                if (step.fresh) cancelAll()
                post(step.id, step.notice)
                if (step.openScreen) navigation.requestHelpScreen()
            }
        }
    }

    private fun post(id: Int, notice: HelpNotice) {
        val texts = context.localized(language())
        val title = texts.getString(R.string.help_notification_title)
        val lead = when (notice.level) {
            HelpNoticeLevel.ORANGE -> notice.offerText ?: texts.getString(UiR.string.help_support_orange)
            HelpNoticeLevel.RED -> texts.getString(UiR.string.help_support_red)
        }
        val body = if (notice.curatorNotNotified) "$lead\n${texts.getString(UiR.string.help_curator_not_notified)}" else lead
        val publicVersion = Notification.Builder(context, AppChannels.HELP)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(title)
            .build()
        val builder = Notification.Builder(context, AppChannels.HELP)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(activity(HelpRequest.Open))
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setShowWhen(true)
            // На заблокированном экране только нейтральный заголовок.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
        val icon = Icon.createWithResource(context, SMALL_ICON)
        for (action in notice.actions) {
            val built = when (action) {
                is HelpNoticeAction.Call ->
                    Notification.Action.Builder(icon, texts.getString(roleText(action.role)), activity(HelpRequest.Call(action.role)))
                HelpNoticeAction.FeelsBetter ->
                    Notification.Action.Builder(icon, texts.getString(UiR.string.help_feel_better), feelsBetter())
            }
            builder.addAction(built.build())
        }
        try {
            manager?.notify(id, builder.build())
        } catch (e: SecurityException) {
            // Уведомления запрещены: экран помощи и кнопки остаются в приложении.
        }
    }

    private fun cancelAll() {
        manager?.cancel(HelpNotificationPlanner.ORANGE_ID)
        manager?.cancel(HelpNotificationPlanner.RED_ID)
    }

    private fun activity(request: HelpRequest): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        when (request) {
            is HelpRequest.Call -> intent.setAction(HelpRequests.ACTION_CALL).putExtra(HelpRequests.EXTRA_ROLE, request.role.name)
            else -> intent.setAction(HelpRequests.ACTION_OPEN)
        }
        return PendingIntent.getActivity(
            context,
            HelpRequests.requestCode(request),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun feelsBetter(): PendingIntent = PendingIntent.getBroadcast(
        context,
        HelpRequests.requestCode(HelpRequest.FeelsBetter),
        Intent(context, HelpActionReceiver::class.java).setAction(HelpRequests.ACTION_FEELS_BETTER),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        val SMALL_ICON = android.R.drawable.ic_dialog_info

        fun roleText(role: ContactRole): Int = when (role) {
            ContactRole.CURATOR -> UiR.string.home_role_curator
            ContactRole.TRUSTED_PERSON -> UiR.string.home_role_trusted
            ContactRole.HELPLINE -> UiR.string.home_role_helpline
            ContactRole.EMERGENCY -> UiR.string.home_role_emergency
        }
    }
}
