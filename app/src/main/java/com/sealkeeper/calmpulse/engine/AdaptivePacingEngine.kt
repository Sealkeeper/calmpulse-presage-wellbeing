package com.sealkeeper.calmpulse.engine

import com.sealkeeper.calmpulse.model.ArousalBand
import com.sealkeeper.calmpulse.model.PhysiologySnapshot
import com.sealkeeper.calmpulse.model.SignalQuality
import kotlin.math.ceil

data class PacingConfig(
    val minPulseConfidence: Float = 55f,
    val minBreathingConfidence: Float = 50f,
    val staleTimeoutMs: Long = 12_000L,
    val switchDwellMs: Long = 15_000L,
    val requiredConsecutiveVotes: Int = 2,
    val elevatedPulseBpm: Float = 92f,
    val moderatePulseBpm: Float = 80f,
    val elevatedBreathingRpm: Float = 19f,
    val moderateBreathingRpm: Float = 15f,
)

data class PacingState(
    val activeProtocol: BreathingProtocol,
    val pendingProtocol: BreathingProtocol?,
    val phase: BreathPhase,
    val phaseIndex: Int,
    val phaseElapsedMs: Long,
    val phaseDurationMs: Long,
    val phaseProgress: Float,
    val remainingSeconds: Int,
    val ringScale: Float,
    val completedCycles: Int,
    val signalQuality: SignalQuality,
    val arousalBand: ArousalBand,
    val tensionNudge: String?,
    val qualityGuidance: String?,
    val noBreathHoldMode: Boolean,
)

/**
 * Deterministic state machine that adapts breathing cadences in real time from
 * contactless SmartSpectra pulse, breathing rate, and confidence signals.
 *
 * Key safety & accessibility guarantees:
 * 1. Never switches protocols mid-breath — transitions commit only on cycle boundaries.
 * 2. Requires sustained hysteresis (consecutive readings + dwell cooldown) to prevent flapping.
 * 3. Smoothly degrades to GENTLE_FALLBACK whenever signal confidence drops or goes stale.
 * 4. Honors No-Breath-Hold accessibility preference across all protocols.
 */
class AdaptivePacingEngine(
    private val config: PacingConfig = PacingConfig(),
) {
    private var activeProtocol: BreathingProtocol = BreathingProtocol.GENTLE_FALLBACK
    private var pendingProtocol: BreathingProtocol? = null
    private var phaseIndex: Int = 0
    private var phaseElapsedMs: Long = 0L
    private var completedCycles: Int = 0

    private var lastGoodSignalMs: Long = -1L
    private var lastProtocolSwitchMs: Long = -1L
    private var candidateProtocol: BreathingProtocol? = null
    private var candidateVotes: Int = 0

    private var latestQuality: SignalQuality = SignalQuality.CALIBRATING
    private var latestArousal: ArousalBand = ArousalBand.UNAVAILABLE
    private var latestNudge: String? = null
    private var latestGuidance: String? = "Center your face in soft, even light while CalmPulse calibrates."
    private var noBreathHoldMode: Boolean = false

    fun setNoBreathHoldMode(enabled: Boolean) {
        if (noBreathHoldMode == enabled) return
        noBreathHoldMode = enabled
        val adapted = activeProtocol.accessibleVariant(enabled)
        if (adapted != activeProtocol) {
            pendingProtocol = adapted
        }
    }

    fun reset() {
        activeProtocol = BreathingProtocol.GENTLE_FALLBACK
        pendingProtocol = null
        phaseIndex = 0
        phaseElapsedMs = 0L
        completedCycles = 0
        lastGoodSignalMs = -1L
        lastProtocolSwitchMs = -1L
        candidateProtocol = null
        candidateVotes = 0
        latestQuality = SignalQuality.CALIBRATING
        latestArousal = ArousalBand.UNAVAILABLE
        latestNudge = null
        latestGuidance = "Center your face in soft, even light while CalmPulse calibrates."
    }

    /**
     * Ingests a new contactless physiology snapshot and computes target protocol recommendations.
     */
    fun onSnapshot(snapshot: PhysiologySnapshot): PacingState {
        val nowMs = snapshot.timestampMs
        val pulseUsable = snapshot.pulseBpm != null && snapshot.pulseConfidence >= config.minPulseConfidence
        val breathingUsable =
            snapshot.breathingRpm != null && snapshot.breathingConfidence >= config.minBreathingConfidence

        if (!snapshot.hasAnyVital()) {
            latestQuality = if (lastGoodSignalMs >= 0L && nowMs - lastGoodSignalMs > config.staleTimeoutMs) {
                SignalQuality.STALE
            } else {
                SignalQuality.CALIBRATING
            }
            latestArousal = ArousalBand.UNAVAILABLE
            latestNudge = null
            latestGuidance = buildQualityGuidance(latestQuality, snapshot.validationHint)
            scheduleProtocolCandidate(BreathingProtocol.GENTLE_FALLBACK, nowMs, bypassDwell = latestQuality == SignalQuality.STALE)
            return currentState()
        }

        if (!pulseUsable && !breathingUsable) {
            latestQuality = SignalQuality.LOW_CONFIDENCE
            latestArousal = ArousalBand.UNAVAILABLE
            latestNudge = null
            latestGuidance = buildQualityGuidance(SignalQuality.LOW_CONFIDENCE, snapshot.validationHint)
            scheduleProtocolCandidate(BreathingProtocol.GENTLE_FALLBACK, nowMs, bypassDwell = false)
            return currentState()
        }

        // We have at least one confident physiological signal.
        lastGoodSignalMs = nowMs
        latestQuality = SignalQuality.GOOD
        latestGuidance = null

        val band = classifyArousal(
            pulseBpm = if (pulseUsable) snapshot.pulseBpm else null,
            breathingRpm = if (breathingUsable) snapshot.breathingRpm else null,
        )
        latestArousal = band

        val recommendedRaw = when (band) {
            ArousalBand.ELEVATED -> BreathingProtocol.PHYSIOLOGICAL_SIGH
            ArousalBand.MODERATE -> BreathingProtocol.FOUR_SEVEN_EIGHT
            ArousalBand.CALM -> BreathingProtocol.BOX_BREATHING
            ArousalBand.UNAVAILABLE -> BreathingProtocol.GENTLE_FALLBACK
        }
        val recommended = recommendedRaw.accessibleVariant(noBreathHoldMode)

        // First transition out of calibration can happen promptly once consecutive votes pass.
        val departingCalibration = activeProtocol == BreathingProtocol.GENTLE_FALLBACK && lastProtocolSwitchMs < 0L
        scheduleProtocolCandidate(recommended, nowMs, bypassDwell = departingCalibration)

        latestNudge = when (band) {
            ArousalBand.ELEVATED -> {
                if (activeProtocol == BreathingProtocol.PHYSIOLOGICAL_SIGH) {
                    "Elevated pace noticed — stay with the long exhale on Physiological Sigh."
                } else {
                    "Elevated pace noticed — easing into Physiological Sigh after this breath."
                }
            }
            ArousalBand.MODERATE -> {
                if (activeProtocol == recommended) {
                    "Unwinding steady tension with ${activeProtocol.displayName}."
                } else {
                    "Moderate pace noticed — transitioning to ${recommended.displayName} next cycle."
                }
            }
            ArousalBand.CALM -> null
            ArousalBand.UNAVAILABLE -> null
        }

        return currentState()
    }

    /**
     * Advances the breathing clock by [deltaMs] and optionally checks signal staleness against [nowMs].
     * Returns whether a breath phase transition occurred during this tick.
     */
    fun advance(deltaMs: Long, nowMs: Long? = null): Boolean {
        if (deltaMs < 0L) return false

        if (nowMs != null && lastGoodSignalMs >= 0L && nowMs - lastGoodSignalMs > config.staleTimeoutMs) {
            if (latestQuality != SignalQuality.STALE) {
                latestQuality = SignalQuality.STALE
                latestArousal = ArousalBand.UNAVAILABLE
                latestNudge = null
                latestGuidance = buildQualityGuidance(SignalQuality.STALE, null)
                if (activeProtocol != BreathingProtocol.GENTLE_FALLBACK) {
                    pendingProtocol = BreathingProtocol.GENTLE_FALLBACK
                }
            }
        }

        var remaining = deltaMs
        var phaseChanged = false
        while (remaining > 0L) {
            val currentStep = currentSteps()[phaseIndex]
            val timeLeftInPhase = currentStep.durationMs - phaseElapsedMs
            if (remaining >= timeLeftInPhase) {
                remaining -= timeLeftInPhase
                phaseElapsedMs = 0L
                phaseIndex += 1
                phaseChanged = true
                if (phaseIndex >= currentSteps().size) {
                    phaseIndex = 0
                    completedCycles += 1
                    pendingProtocol?.let { next ->
                        activeProtocol = next.accessibleVariant(noBreathHoldMode)
                        pendingProtocol = null
                        if (nowMs != null) {
                            lastProtocolSwitchMs = nowMs
                        }
                    }
                }
            } else {
                phaseElapsedMs += remaining
                remaining = 0L
            }
        }
        return phaseChanged
    }

    fun currentState(): PacingState {
        val steps = currentSteps()
        val step = steps[phaseIndex]
        val progress = (phaseElapsedMs.toFloat() / step.durationMs.toFloat()).coerceIn(0f, 1f)
        val remainingMs = (step.durationMs - phaseElapsedMs).coerceAtLeast(0L)
        val remainingSeconds = ceil(remainingMs / 1000.0).toInt().coerceAtLeast(1)
        val ringScale = computeRingScale(step.phase, progress)

        return PacingState(
            activeProtocol = activeProtocol,
            pendingProtocol = pendingProtocol,
            phase = step.phase,
            phaseIndex = phaseIndex,
            phaseElapsedMs = phaseElapsedMs,
            phaseDurationMs = step.durationMs,
            phaseProgress = progress,
            remainingSeconds = remainingSeconds,
            ringScale = ringScale,
            completedCycles = completedCycles,
            signalQuality = latestQuality,
            arousalBand = latestArousal,
            tensionNudge = latestNudge,
            qualityGuidance = latestGuidance,
            noBreathHoldMode = noBreathHoldMode,
        )
    }

    private fun currentSteps(): List<PhaseStep> = activeProtocol.steps

    private fun classifyArousal(pulseBpm: Float?, breathingRpm: Float?): ArousalBand {
        val elevatedPulse = pulseBpm != null && pulseBpm >= config.elevatedPulseBpm
        val elevatedBreathing = breathingRpm != null && breathingRpm >= config.elevatedBreathingRpm
        if (elevatedPulse || elevatedBreathing) {
            return ArousalBand.ELEVATED
        }

        val moderatePulse = pulseBpm != null && pulseBpm >= config.moderatePulseBpm
        val moderateBreathing = breathingRpm != null && breathingRpm >= config.moderateBreathingRpm
        if (moderatePulse || moderateBreathing) {
            return ArousalBand.MODERATE
        }

        return ArousalBand.CALM
    }

    private fun scheduleProtocolCandidate(
        recommended: BreathingProtocol,
        nowMs: Long,
        bypassDwell: Boolean,
    ) {
        val target = recommended.accessibleVariant(noBreathHoldMode)
        if (target == activeProtocol) {
            pendingProtocol = null
            candidateProtocol = null
            candidateVotes = 0
            return
        }

        if (candidateProtocol == target) {
            candidateVotes += 1
        } else {
            candidateProtocol = target
            candidateVotes = 1
        }

        val dwellSatisfied = bypassDwell ||
            lastProtocolSwitchMs < 0L ||
            (nowMs - lastProtocolSwitchMs) >= config.switchDwellMs

        if (candidateVotes >= config.requiredConsecutiveVotes && dwellSatisfied) {
            pendingProtocol = target
        }
    }

    private fun computeRingScale(phase: BreathPhase, progress: Float): Float {
        return when (phase) {
            BreathPhase.INHALE -> 0.40f + (0.92f - 0.40f) * progress
            BreathPhase.TOP_OFF_INHALE -> 0.92f + (1.00f - 0.92f) * progress
            BreathPhase.HOLD_IN -> 0.92f + 0.03f * progress
            BreathPhase.EXHALE -> 0.95f - (0.95f - 0.40f) * progress
            BreathPhase.HOLD_OUT -> 0.40f
        }
    }

    private fun buildQualityGuidance(quality: SignalQuality, validationHint: String?): String {
        val cleanedHint = validationHint?.trim()?.takeIf { it.isNotEmpty() }
        return when (quality) {
            SignalQuality.CALIBRATING ->
                cleanedHint ?: "Calibrating contactless signal — using Gentle 4-6 Pace while warming up."
            SignalQuality.LOW_CONFIDENCE ->
                cleanedHint?.let { "$it — holding steady on Gentle 4-6 Pace." }
                    ?: "Low signal confidence — pause movement and face soft light. Using Gentle 4-6 Pace."
            SignalQuality.STALE ->
                "Camera signal paused or obstructed — continuing safely on Gentle 4-6 Pace."
            SignalQuality.GOOD -> ""
        }
    }
}
