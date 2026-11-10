package app.companion.core.privacy

/**
 * Прямоугольная область лица в пикселях Кадра. Содержит только положение и размер (6.10):
 * без личности, биометрических признаков и сравнения с другими лицами.
 */
data class FaceBox(val left: Int, val top: Int, val width: Int, val height: Int) {
    init {
        require(width >= 0 && height >= 0) { "FaceBox size must be non-negative" }
    }

    val right: Int get() = left + width
    val bottom: Int get() = top + height
}
