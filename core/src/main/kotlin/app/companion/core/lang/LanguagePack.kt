package app.companion.core.lang

import app.companion.core.evening.BaseModeTemplates
import app.companion.core.filter.FallbackTexts
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import kotlinx.coroutines.flow.StateFlow

/** Языковой набор, загружается из lang/{tag}.json. */
data class LanguagePack(
    val language: Language,
    val lists: LanguageLists,
    val fallbacks: FallbackTexts,          // Нейтральные_резервные_формулировки по типу и форме обращения
    val templates: BaseModeTemplates,      // вопросы и реплики вечера в Базовом_режиме
    val uiStringsComplete: Boolean,        // проверяется при сборке по ресурсам Android
)

data class LanguageLists(
    val assumptionMarkers: List<String>,                  // Список_маркеров_предположения
    val forbidden: Map<ForbiddenCategory, List<String>>,  // Список_запрещённых_выражений, все словоформы
    val actions: List<ActionEntry>,                       // Список_действий: лемма + словоформы
    val supports: List<String>,                           // Список_опор
    val praise: List<String>,                             // Список_похвалы
    val dangerSignals: List<String>,                      // Список_сигналов_опасности
    val legalTopics: List<LegalTopic>,                    // Список_правовых_тем (тема PUNISHMENT для 11.7)
    val dismissCommands: List<String>,                    // «Всё в порядке»
    val whyPhrases: List<String>,                         // «Почему ты так сказал?»
    val imperativeStarts: List<String>,                   // глаголы повелительного наклонения для 13.3 (расширение дизайна)
    val lawyerRedirects: List<String>,                    // «Это лучше уточнить у адвоката»
    val supportPhrases: List<String>,                     // фразы поддержки красного экрана (18.8), по одному предложению
    val stopwords: Set<String>,                           // для LanguageDetector
)

enum class ForbiddenCategory { LEGAL_GUARANTEE, EVASION_ADVICE, DIAGNOSIS, PUNISHMENT, ACCUSATION }

data class ActionEntry(val lemma: String, val forms: List<String>)

data class LegalTopic(val phrase: String, val kind: LegalKind)

enum class LegalKind { LEGAL, PUNISHMENT }

interface LocalizationManager {
    val selected: StateFlow<Language>
    val addressForm: StateFlow<AddressForm>

    /** 19.5: только языки с полным набором. */
    fun availableLanguages(): List<Language>
    fun pack(language: Language = selected.value): LanguagePack

    /** 19.4 */
    suspend fun select(language: Language)

    /** 11.4 */
    suspend fun selectAddressForm(form: AddressForm)
}
