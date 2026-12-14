package com.sealkeeper.calmpulse.engine

/**
 * Individual phase inside a guided breathing cycle.
 */
enum class BreathPhase(
    val shortLabel: String,
    val spokenCue: String,
    val targetRingScale: Float,
) {
    INHALE("Inhale", "Breathe in gently", 0.92f),
    TOP_OFF_INHALE("Top-off", "Second short sniff in", 1.00f),
    HOLD_IN("Hold", "Hold softly", 0.94f),
    EXHALE("Exhale", "Long, slow exhale", 0.40f),
    HOLD_OUT("Rest", "Pause softly", 0.40f),
}

data class PhaseStep(
    val phase: BreathPhase,
    val durationMs: Long,
) {
    init {
        require(durationMs > 0L) { "Phase duration must be positive" }
    }
}

/**
 * Evidence-informed everyday relaxation breathing cadences.
 * Each cadence supports automatic switching based on live contactless signals,
 * plus hold-free accessibility adaptation for users who find breath holds uncomfortable.
 */
enum class BreathingProtocol(
    val displayName: String,
    val cadenceSummary: String,
    val purposeSummary: String,
    val steps: List<PhaseStep>,
) {
    BOX_BREATHING(
        displayName = "Box Breathing",
        cadenceSummary = "4s in · 4s hold · 4s out · 4s rest",
        purposeSummary = "Steady grounding rhythm for baseline focus and calm.",
        steps = listOf(
            PhaseStep(BreathPhase.INHALE, 4_000L),
            PhaseStep(BreathPhase.HOLD_IN, 4_000L),
            PhaseStep(BreathPhase.EXHALE, 4_000L),
            PhaseStep(BreathPhase.HOLD_OUT, 4_000L),
        ),
    ),
    FOUR_SEVEN_EIGHT(
        displayName = "4-7-8 Calm",
        cadenceSummary = "4s in · 7s hold · 8s out",
        purposeSummary = "Extended exhale cadence to unwind moderate tension.",
        steps = listOf(
            PhaseStep(BreathPhase.INHALE, 4_000L),
            PhaseStep(BreathPhase.HOLD_IN, 7_000L),
            PhaseStep(BreathPhase.EXHALE, 8_000L),
        ),
    ),
    PHYSIOLOGICAL_SIGH(
        displayName = "Physiological Sigh",
        cadenceSummary = "2s in · 1s top-off · 6s exhale · 1s rest",
        purposeSummary = "Double-inhale, long-exhale down-regulation for elevated pace.",
        steps = listOf(
            PhaseStep(BreathPhase.INHALE, 2_000L),
            PhaseStep(BreathPhase.TOP_OFF_INHALE, 1_000L),
            PhaseStep(BreathPhase.EXHALE, 6_000L),
            PhaseStep(BreathPhase.HOLD_OUT, 1_000L),
        ),
    ),
    GENTLE_FALLBACK(
        displayName = "Gentle 4-6 Pace",
        cadenceSummary = "4s in · 6s out (no breath-hold)",
        purposeSummary = "Comfortable, hold-free fallback during calibration or low signal.",
        steps = listOf(
            PhaseStep(BreathPhase.INHALE, 4_000L),
            PhaseStep(BreathPhase.EXHALE, 6_000L),
        ),
    );

    val totalCycleMs: Long
        get() = steps.sumOf { it.durationMs }

    val hasBreathHold: Boolean
        get() = steps.any { it.phase == BreathPhase.HOLD_IN || it.phase == BreathPhase.HOLD_OUT }

    /**
     * Returns a hold-free accessible equivalent when the user enables No-Breath-Hold mode.
     */
    fun accessibleVariant(noBreathHoldMode: Boolean): BreathingProtocol {
        if (!noBreathHoldMode) return this
        return when (this) {
            BOX_BREATHING, FOUR_SEVEN_EIGHT -> GENTLE_FALLBACK
            PHYSIOLOGICAL_SIGH -> PHYSIOLOGICAL_SIGH
            GENTLE_FALLBACK -> GENTLE_FALLBACK
        }
    }
}
