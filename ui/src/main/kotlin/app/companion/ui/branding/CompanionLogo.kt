package app.companion.ui.branding

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.companion.ui.R

/**
 * Логотип_организации (24.2, 24.3): `drawable-nodpi/companion_logo.png`, сгенерированный
 * `tools/make_logo_assets.py` без метаданных исходника (24.4). Скруглённые углы, чтобы светлый
 * фон картинки не выглядел обрезанным квадратом на тёмной теме.
 */
@Composable
fun CompanionLogo(modifier: Modifier = Modifier, size: Dp = 96.dp) {
    Image(
        painter = painterResource(R.drawable.companion_logo),
        contentDescription = stringResource(R.string.logo_description),
        modifier = modifier.size(size).clip(RoundedCornerShape(size * 0.16f)),
    )
}
