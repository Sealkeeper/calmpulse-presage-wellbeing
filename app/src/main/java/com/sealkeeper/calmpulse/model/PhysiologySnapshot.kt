package com.sealkeeper.calmpulse.model

/**
 * Signal readiness classification derived from SmartSpectra confidence,
 * stability flags, validation status, and sample freshness.
 */
enum class SignalQuality {
    CALIBRATING,
    LOW_CONFIDENCE,
    GOOD,
    STALE,
}

/**
 * Everyday relaxation / arousal state band.
 * Strictly informational for breathing cadence adaptation — never diagnostic or clinical.
 */
enum class ArousalBand {
    UNAVAILABLE,
    CALM,
    MODERATE,
    ELEVATED,
}

/**
 * Immutable, ephemeral snapshot of contactless SmartSpectra metrics.
 * Kept strictly in volatile RAM and never serialized to persistent storage.
 */
data class PhysiologySnapshot(
    val pulseBpm: Float? = null,
    val pulseConfidence: Float = 0f,
    val pulseStable: Boolean = false,
    val breathingRpm: Float? = null,
    val breathingConfidence: Float = 0f,
    val breathingStable: Boolean = false,
    val hrvRmssdMs: Double? = null,
    val hrvConfidence: Float = 0f,
    val validationCode: String? = null,
    val validationHint: String? = null,
    val timestampMs: Long = 0L,
) {
    fun hasAnyVital(): Boolean = pulseBpm != null || breathingRpm != null
}
