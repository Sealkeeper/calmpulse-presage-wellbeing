package com.sealkeeper.calmpulse.sdk

import com.presagetech.smartspectra.ValidationStatus
import com.presagetech.smartspectra.proto.MetricsProto.Metrics
import com.sealkeeper.calmpulse.model.PhysiologySnapshot

/**
 * Pure mapper translating official Presage SmartSpectra protobuf [Metrics] payloads
 * into CalmPulse's immutable [PhysiologySnapshot].
 *
 * Follows Presage's official recommended UI handling:
 * - Preserves the last valid peak-driven rate sample (pulse, breathing, HRV) when an
 *   intermediate metrics emission contains no new peak sample.
 * - Extracts confidence (0..100) and stability flags directly from MeasurementWithConfidence.
 * - Clears retained state cleanly on session start/stop via [reset].
 */
class SmartSpectraMetricsMapper {
    private var lastPulseBpm: Float? = null
    private var lastPulseConfidence: Float = 0f
    private var lastPulseStable: Boolean = false

    private var lastBreathingRpm: Float? = null
    private var lastBreathingConfidence: Float = 0f
    private var lastBreathingStable: Boolean = false

    private var lastHrvRmssdMs: Double? = null
    private var lastHrvConfidence: Float = 0f

    fun reset() {
        lastPulseBpm = null
        lastPulseConfidence = 0f
        lastPulseStable = false
        lastBreathingRpm = null
        lastBreathingConfidence = 0f
        lastBreathingStable = false
        lastHrvRmssdMs = null
        lastHrvConfidence = 0f
    }

    fun map(
        metrics: Metrics,
        validationStatus: ValidationStatus? = null,
        nowMs: Long,
    ): PhysiologySnapshot {
        if (metrics.hasCardio()) {
            val latestPulse = metrics.cardio.pulseRateList
                .lastOrNull { it.timestamp > 0L && it.value > 0f }
            if (latestPulse != null) {
                lastPulseBpm = latestPulse.value
                lastPulseConfidence = latestPulse.confidence
                lastPulseStable = latestPulse.stable
            }

            val latestHrv = metrics.cardio.hrvList
                .lastOrNull { it.timestamp > 0L && it.rmssd > 0.0 }
            if (latestHrv != null) {
                lastHrvRmssdMs = latestHrv.rmssd
                lastHrvConfidence = latestHrv.confidence
            }
        }

        if (metrics.hasBreathing() && metrics.breathing.rateCount > 0) {
            val latestBreath = metrics.breathing.rateList
                .lastOrNull { it.timestamp > 0L && it.value > 0f }
            if (latestBreath != null) {
                lastBreathingRpm = latestBreath.value
                lastBreathingConfidence = latestBreath.confidence
                lastBreathingStable = latestBreath.stable
            }
        }

        return PhysiologySnapshot(
            pulseBpm = lastPulseBpm,
            pulseConfidence = lastPulseConfidence,
            pulseStable = lastPulseStable,
            breathingRpm = lastBreathingRpm,
            breathingConfidence = lastBreathingConfidence,
            breathingStable = lastBreathingStable,
            hrvRmssdMs = lastHrvRmssdMs,
            hrvConfidence = lastHrvConfidence,
            validationCode = validationStatus?.code?.name,
            validationHint = validationStatus?.hint,
            timestampMs = nowMs,
        )
    }
}
