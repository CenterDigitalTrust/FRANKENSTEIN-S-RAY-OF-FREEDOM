package app.companion.demo

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.companion.R
import app.companion.core.model.Level
import app.companion.sensors.SensorServiceDependencies
import app.companion.ui.theme.LocalizedContent

/**
 * Вход в отладочную панель демо (задача 29.1). Есть только в debug: в release тот же `DemoOverlay`
 * из `src/release` ничего не показывает, поэтому `MainActivity` не ссылается на классы панели.
 *
 * Кнопка «Демо» видна только на главном экране ([onHome]) в нижнем левом углу. Панель показывается
 * на Выбранном_языке; после нажатия на красный набор панель закрывается, чтобы был виден экран помощи.
 */
@Composable
fun DemoOverlay(onHome: Boolean) {
    var open by remember { mutableStateOf(false) }
    var lastSent by remember { mutableStateOf<DemoCase?>(null) }
    val context = LocalContext.current.applicationContext
    if (onHome) {
        Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomStart) {
            SmallFloatingActionButton(onClick = { open = true }) {
                LocalizedContent(SensorServiceDependencies.get().language()) {
                    Text(stringResource(R.string.demo_open), modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
    }
    if (open) {
        val language = remember { SensorServiceDependencies.get().language() }
        LocalizedContent(language) {
            DemoPanel(
                lastSent = lastSent,
                onSend = { case ->
                    DemoSender.send(context, case)
                    lastSent = case
                    if (case.level == Level.RED) open = false
                },
                onClose = { open = false },
            )
        }
    }
}
