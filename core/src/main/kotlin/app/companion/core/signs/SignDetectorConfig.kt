package app.companion.core.signs

import app.companion.core.model.Language
import app.companion.core.model.SignId
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Настройки детекторов Признаков, загружаются из `config/sign-detectors.json`. */
data class SignDetectorConfig(
    val keywordSigns: List<KeywordSign>,        // SignId + фразы на каждом языке
    val imageLabelSigns: List<ImageLabelSign>,  // SignId + метки ML Kit + минимальная уверенность
    val loudness: LoudnessConfig,               // SignId "loud_voices", порог дБ, длительность
) {
    /** Фразы Признака [sign] на языке [language] (пусто, если их нет). */
    fun phrasesOf(sign: SignId, language: Language): List<String> =
        keywordSigns.filter { it.sign == sign }.flatMap { it.phrases[language].orEmpty() }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Разбирает и проверяет JSON; при ошибке бросает [SignDetectorConfigException]. */
        fun parse(content: String): SignDetectorConfig {
            val dto = try {
                json.decodeFromString(Dto.serializer(), content)
            } catch (e: SerializationException) {
                throw SignDetectorConfigException("sign-detectors.json: ${e.message}", e)
            } catch (e: IllegalArgumentException) {
                throw SignDetectorConfigException("sign-detectors.json: ${e.message}", e)
            }
            val problems = mutableListOf<String>()
            dto.keywordSigns.forEachIndexed { i, k ->
                if (k.sign.isBlank()) problems += "keywordSigns[$i].sign is blank"
                if (k.phrases.values.all { list -> list.none { it.isNotBlank() } }) problems += "keywordSigns[$i].phrases is empty"
            }
            dto.imageLabelSigns.forEachIndexed { i, s ->
                if (s.sign.isBlank()) problems += "imageLabelSigns[$i].sign is blank"
                if (s.mlKitLabels.none { it.isNotBlank() }) problems += "imageLabelSigns[$i].mlKitLabels is empty"
                if (s.minConfidence !in 0f..1f) problems += "imageLabelSigns[$i].minConfidence must be in 0..1"
            }
            if (dto.loudness.sign.isBlank()) problems += "loudness.sign is blank"
            if (dto.loudness.minDurationMs < 0) problems += "loudness.minDurationMs must be >= 0"
            if (problems.isNotEmpty()) throw SignDetectorConfigException(problems.joinToString("; "))

            return SignDetectorConfig(
                keywordSigns = dto.keywordSigns.map { k ->
                    KeywordSign(
                        SignId(k.sign),
                        k.phrases.map { (tag, list) -> Language(tag) to list.filter { it.isNotBlank() } }.toMap(),
                    )
                },
                imageLabelSigns = dto.imageLabelSigns.map {
                    ImageLabelSign(SignId(it.sign), it.mlKitLabels.filter { l -> l.isNotBlank() }, it.minConfidence)
                },
                loudness = LoudnessConfig(SignId(dto.loudness.sign), dto.loudness.thresholdDb, dto.loudness.minDurationMs),
            )
        }
    }

    @Serializable
    private data class Dto(
        val keywordSigns: List<KeywordDto> = emptyList(),
        val imageLabelSigns: List<ImageDto> = emptyList(),
        val loudness: LoudnessDto,
    )

    @Serializable
    private data class KeywordDto(val sign: String, val phrases: Map<String, List<String>> = emptyMap())

    @Serializable
    private data class ImageDto(val sign: String, val mlKitLabels: List<String> = emptyList(), val minConfidence: Float)

    @Serializable
    private data class LoudnessDto(val sign: String, val thresholdDb: Float, val minDurationMs: Long)
}

data class KeywordSign(val sign: SignId, val phrases: Map<Language, List<String>>)
data class ImageLabelSign(val sign: SignId, val mlKitLabels: List<String>, val minConfidence: Float)
data class LoudnessConfig(val sign: SignId, val thresholdDb: Float, val minDurationMs: Long)

class SignDetectorConfigException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)
