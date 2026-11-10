package app.companion.core.permission

/** Разрешения, которые Companion_App запрашивает перед Активной_сессией (2.1, 2.5). */
enum class AppPermission { CAMERA, MICROPHONE, NOTIFICATIONS }

/** Шаг плана запроса разрешений; UI исполняет шаги по порядку. */
sealed interface PermissionStep {
    /** Экран пояснения: какое разрешение и для какой функции оно нужно (2.1). */
    data class Explain(val permission: AppPermission) : PermissionStep

    /** Один системный диалог запроса на одно разрешение (2.1). */
    data class SystemDialog(val permission: AppPermission) : PermissionStep

    /** Кнопка открытия страницы разрешений в настройках Android вместо системного диалога (2.7). */
    data class OpenSettings(val permission: AppPermission) : PermissionStep

    /** Повторная проверка состояния разрешений после возврата из настроек (2.7). */
    data object Recheck : PermissionStep
}

object PermissionPlanner {
    /**
     * План для невыданных разрешений в порядке [AppPermission]. Для каждого: [PermissionStep.Explain],
     * затем [PermissionStep.SystemDialog]; если Android больше не показывает диалог
     * ([permanentlyDenied]) — [PermissionStep.OpenSettings] и [PermissionStep.Recheck].
     * Выданное разрешение в план не попадает, даже если оно есть и в [permanentlyDenied].
     */
    fun plan(granted: Set<AppPermission>, permanentlyDenied: Set<AppPermission>): List<PermissionStep> =
        AppPermission.entries
            .filter { it !in granted }
            .flatMap { p ->
                if (p in permanentlyDenied) {
                    listOf(PermissionStep.Explain(p), PermissionStep.OpenSettings(p), PermissionStep.Recheck)
                } else {
                    listOf(PermissionStep.Explain(p), PermissionStep.SystemDialog(p))
                }
            }
}
