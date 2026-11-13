package app.companion.ui.theme

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.companion.core.model.Language
import java.util.Locale

/**
 * Показывает [content] на [language]: строковые ресурсы берутся из values-uk / values-ru / values.
 * Так экран согласия сразу выходит на Выбранном_языке (1.1, 19.3), без перезапуска Activity.
 * При `null` используется язык системы.
 */
@Composable
fun LocalizedContent(language: Language?, content: @Composable () -> Unit) {
    if (language == null) {
        content()
        return
    }
    val base = LocalContext.current
    val baseConfiguration = LocalConfiguration.current
    val localized = remember(base, baseConfiguration, language) {
        val configuration = Configuration(baseConfiguration).apply {
            setLocales(LocaleList(Locale.forLanguageTag(language.tag)))
        }
        LocalizedContextWrapper(base, base.createConfigurationContext(configuration).resources) to configuration
    }
    CompositionLocalProvider(
        LocalContext provides localized.first,
        LocalConfiguration provides localized.second,
        LocalResources provides localized.first.resources,
        content = content,
    )
}

/** Оставляет исходный контекст (Activity) доступным по цепочке обёрток, подменяя только ресурсы. */
private class LocalizedContextWrapper(
    base: Context,
    private val localizedResources: Resources,
) : ContextWrapper(base) {
    override fun getResources(): Resources = localizedResources
}
