package app.companion.core.evening

/**
 * Баланс Положительных_откликов и Замечаний вечернего диалога (11.5).
 * Замечание допускается, только если positives ≥ 4 × (remarks + 1); отклонённое Замечание не показывается
 * и в [remarks] не входит. Оба числа сохраняются в Записи_сессии вечернего диалога.
 */
class FeedbackBalance(positives: Int = 0, remarks: Int = 0) {
    init {
        require(positives >= 0 && remarks >= 0) { "counts must be non-negative" }
        require(positives >= RATIO * remarks) { "initial counts violate the 4:1 ratio" }
    }

    var positives: Int = positives
        private set
    var remarks: Int = remarks
        private set

    /** Замечания, отброшенные до показа. */
    var rejectedRemarks: Int = 0
        private set

    fun onPositive() {
        positives++
    }

    /** `true` — Замечание можно показать (и оно учтено); `false` — его нужно отбросить. */
    fun tryRemark(): Boolean {
        if (positives >= RATIO * (remarks + 1)) {
            remarks++
            return true
        }
        rejectedRemarks++
        return false
    }

    companion object {
        const val RATIO = 4
    }
}
