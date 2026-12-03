package app.companion.speech

import android.content.Context
import android.os.Build
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import app.companion.core.model.Language
import app.companion.core.speech.SpeechStatus
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Наличие офлайн-распознавателя для языка (7.4). */
enum class LanguageSupport {
    /** Модель установлена (или проверка недоступна ниже API 33, ошибки обрабатывает движок): распознавание работает. */
    INSTALLED,

    /** Модель можно скачать (или скачивание уже идёт), но сейчас её нет. */
    DOWNLOADABLE,

    /** Офлайн-распознавания для языка нет. */
    UNSUPPORTED,
}

/** Чистые правила разбора ответа `checkRecognitionSupport`. */
object LanguageSupportRules {
    /**
     * [tag] сравнивается с тегами из списков без учёта регистра и разделителя `_`/`-`.
     * Тег без региона в списке (например, `uk`) подходит к любому региону того же языка.
     */
    fun classify(
        tag: String,
        installed: Collection<String>,
        pending: Collection<String>,
        supported: Collection<String>,
    ): LanguageSupport = when {
        matches(tag, installed) -> LanguageSupport.INSTALLED
        matches(tag, pending) || matches(tag, supported) -> LanguageSupport.DOWNLOADABLE
        else -> LanguageSupport.UNSUPPORTED
    }

    /** Статус движка для языка без установленной модели; `null` — распознавание доступно. */
    fun toStatus(support: LanguageSupport): SpeechStatus? =
        if (support == LanguageSupport.INSTALLED) null else SpeechStatus.UNAVAILABLE_LANGUAGE

    private fun matches(tag: String, list: Collection<String>): Boolean {
        val wanted = normalize(tag)
        val wantedLang = wanted.substringBefore('-')
        return list.any {
            val t = normalize(it)
            t == wanted || (!t.contains('-') && t == wantedLang)
        }
    }

    private fun normalize(tag: String) = tag.trim().replace('_', '-').lowercase()
}

/**
 * Проверяет офлайн-распознавание Выбранного_языка через `SpeechRecognizer.checkRecognitionSupport` (API 33+)
 * по спискам `installedOnDeviceLanguages`, `pendingOnDeviceLanguages`, `supportedOnDeviceLanguages` (7.4).
 * Без ответа за [timeoutMs] мс или при ошибке язык считается неподдерживаемым.
 * Ниже API 33 `checkRecognitionSupport` отсутствует, поэтому для допустимого языка возвращается
 * [LanguageSupport.INSTALLED], а ошибки распознавания обрабатываются перезапуском 7.3/7.5 (7.10, Д14).
 */
class LanguageSupportChecker(
    context: Context,
    private val timeoutMs: Long = 3_000,
    private val mainThread: MainThread = HandlerMainThread(),
) {
    private val context = context.applicationContext

    suspend fun check(language: Language): LanguageSupport {
        val tag = recognizerLocaleTag(language) ?: return LanguageSupport.UNSUPPORTED
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return LanguageSupport.INSTALLED
        return withTimeoutOrNull(timeoutMs) { querySupport(tag) } ?: LanguageSupport.UNSUPPORTED
    }

    /** Статус для [SpeechEngine][app.companion.core.speech.SpeechEngine]; `null` — язык поддерживается. */
    suspend fun unavailableStatus(language: Language): SpeechStatus? = LanguageSupportRules.toStatus(check(language))

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun querySupport(tag: String): LanguageSupport = suspendCancellableCoroutine { cont ->
        // Распознаватель создаётся, опрашивается и уничтожается только на главном потоке.
        var recognizer: SpeechRecognizer? = null
        fun finish(result: LanguageSupport) {
            recognizer?.destroy()
            recognizer = null
            if (cont.isActive) cont.resume(result)
        }
        mainThread.post {
            if (!cont.isActive) return@post
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                finish(LanguageSupport.UNSUPPORTED)
                return@post
            }
            val sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = sr
            sr.checkRecognitionSupport(
                AndroidRecognizer.recognitionIntent(tag),
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) = finish(
                        LanguageSupportRules.classify(
                            tag,
                            installed = support.installedOnDeviceLanguages,
                            pending = support.pendingOnDeviceLanguages,
                            supported = support.supportedOnDeviceLanguages,
                        ),
                    )

                    override fun onError(error: Int) = finish(LanguageSupport.UNSUPPORTED)
                },
            )
        }
        cont.invokeOnCancellation {
            mainThread.post {
                recognizer?.destroy()
                recognizer = null
            }
        }
    }
}
