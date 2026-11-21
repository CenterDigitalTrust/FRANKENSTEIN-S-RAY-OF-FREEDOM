package app.companion.ui.records

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import app.companion.core.escalation.ContactRole
import app.companion.core.model.Level
import app.companion.core.record.RecordKind
import app.companion.core.time.Timestamp
import app.companion.ui.R
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Дата и время начала в часовом поясе записи (14.4) и в языке интерфейса. */
@Composable
internal fun dateTimeText(t: Timestamp): String {
    val locale = currentLocale()
    val zoned = t.toInstant().atZone(t.zone())
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(zoned)
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(zoned)
    return stringResource(R.string.records_started, date, time)
}

@Composable
internal fun timeText(t: Timestamp): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(currentLocale()).format(t.toInstant().atZone(t.zone()))

@Composable
internal fun durationText(seconds: Long?): String = when {
    seconds == null -> stringResource(R.string.records_duration_unknown)
    seconds < 60 -> stringResource(R.string.records_duration_less_minute)
    seconds < 3_600 -> stringResource(R.string.records_duration_minutes, (seconds / 60).toInt())
    else -> stringResource(R.string.records_duration_hours, (seconds / 3_600).toInt(), ((seconds % 3_600) / 60).toInt())
}

@Composable
private fun currentLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

@StringRes
internal fun kindText(kind: RecordKind): Int = when (kind) {
    RecordKind.ACTIVE_SESSION -> R.string.records_kind_session
    RecordKind.EVENING -> R.string.records_kind_evening
}

@StringRes
internal fun levelText(level: Level): Int = when (level) {
    Level.GREEN -> R.string.record_level_green
    Level.YELLOW -> R.string.record_level_yellow
    Level.ORANGE -> R.string.record_level_orange
    Level.RED -> R.string.record_level_red
}

@StringRes
internal fun roleText(role: ContactRole): Int = when (role) {
    ContactRole.CURATOR -> R.string.home_role_curator
    ContactRole.TRUSTED_PERSON -> R.string.home_role_trusted
    ContactRole.HELPLINE -> R.string.home_role_helpline
    ContactRole.EMERGENCY -> R.string.home_role_emergency
}
