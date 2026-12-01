package app.companion.demo

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.companion.R

/**
 * Отладочная панель демо (задача 29.1, только debug): по кнопке на каждый [DemoCases.ALL].
 * Подписи нейтральные, с языком вероятности («возможно»), и называют Сценарий.
 * [lastSent] — подпись последнего отправленного набора; [onSend] передаёт набор в путь Подсказок.
 */
@Composable
fun DemoPanel(
    lastSent: DemoCase?,
    onSend: (DemoCase) -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.demo_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.demo_note), style = MaterialTheme.typography.bodySmall)
                DemoCases.ALL.forEach { case ->
                    OutlinedButton(onClick = { onSend(case) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(labelOf(case)))
                    }
                }
                lastSent?.let {
                    Text(
                        stringResource(R.string.demo_sent, stringResource(labelOf(it))),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.demo_close)) }
        },
    )
}

@StringRes
internal fun labelOf(case: DemoCase): Int = when (case.key) {
    DemoCases.REFUSED_OFFER.key -> R.string.demo_refused_offer
    DemoCases.EMPTY_TIME.key -> R.string.demo_empty_time
    DemoCases.DRINK_OFFER.key -> R.string.demo_drink_offer
    DemoCases.CONFLICT.key -> R.string.demo_conflict
    DemoCases.DANGER_SIGNAL.key -> R.string.demo_danger_signal
    else -> R.string.demo_title
}
