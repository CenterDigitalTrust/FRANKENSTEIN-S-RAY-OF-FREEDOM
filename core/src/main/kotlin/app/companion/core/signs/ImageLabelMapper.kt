package app.companion.core.signs

import app.companion.core.model.SignId

/** Переводит метки ML Kit Image Labeling (метка, уверенность) в Признаки по [SignDetectorConfig]. */
class ImageLabelMapper(config: SignDetectorConfig) {
    private val rules = config.imageLabelSigns.map { s ->
        Triple(s.sign, s.mlKitLabels.map { it.lowercase() }.toSet(), s.minConfidence)
    }

    /** Признак выдаётся, если хотя бы одна его метка найдена с уверенностью не ниже minConfidence. */
    fun map(labels: List<Pair<String, Float>>): Set<SignId> =
        rules.filter { (_, names, minConfidence) ->
            labels.any { (label, confidence) -> label.lowercase() in names && confidence >= minConfidence }
        }.mapTo(sortedSetOf(compareBy { it.value })) { it.first }
}
