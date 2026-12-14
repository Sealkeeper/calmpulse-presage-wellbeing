package com.sealkeeper.calmpulse

import com.presagetech.smartspectra.proto.MetricsProto.Breathing
import com.presagetech.smartspectra.proto.MetricsProto.Cardio
import com.presagetech.smartspectra.proto.MetricsProto.Hrv
import com.presagetech.smartspectra.proto.MetricsProto.MeasurementWithConfidence
import com.presagetech.smartspectra.proto.MetricsProto.Metrics
import com.sealkeeper.calmpulse.sdk.SmartSpectraMetricsMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartSpectraMetricsMapperTest {

    @Test
    fun mapsOfficialProtobufCardioBreathingAndHrvPayloads() {
        val mapper = SmartSpectraMetricsMapper()
        val payload = Metrics.newBuilder()
            .setCardio(
                Cardio.newBuilder()
                    .addPulseRate(
                        MeasurementWithConfidence.newBuilder()
                            .setValue(86.4f)
                            .setConfidence(89.5f)
                            .setStable(true)
                            .setTimestamp(1_700_000_000_000L),
                    )
                    .addHrv(
                        Hrv.newBuilder()
                            .setRmssd(42.5)
                            .setConfidence(77.0f)
                            .setStable(true)
                            .setTimestamp(1_700_000_000_000L),
                    ),
            )
            .setBreathing(
                Breathing.newBuilder()
                    .addRate(
                        MeasurementWithConfidence.newBuilder()
                            .setValue(16.2f)
                            .setConfidence(84.0f)
                            .setStable(true)
                            .setTimestamp(1_700_000_000_000L),
                    ),
            )
            .build()

        val snap = mapper.map(payload, validationStatus = null, nowMs = 5_000L)

        assertEquals(86.4f, snap.pulseBpm!!, 0.01f)
        assertEquals(89.5f, snap.pulseConfidence, 0.01f)
        assertTrue(snap.pulseStable)
        assertEquals(16.2f, snap.breathingRpm!!, 0.01f)
        assertEquals(84.0f, snap.breathingConfidence, 0.01f)
        assertEquals(42.5, snap.hrvRmssdMs!!, 0.01)
    }

    @Test
    fun retainsLastValidRateAcrossEmptyIntermediateEmissionsAndClearsOnReset() {
        val mapper = SmartSpectraMetricsMapper()
        val initial = Metrics.newBuilder()
            .setCardio(
                Cardio.newBuilder()
                    .addPulseRate(
                        MeasurementWithConfidence.newBuilder()
                            .setValue(74.0f)
                            .setConfidence(91.0f)
                            .setStable(true)
                            .setTimestamp(1_000L),
                    ),
            )
            .build()

        val first = mapper.map(initial, nowMs = 1_000L)
        assertEquals(74.0f, first.pulseBpm!!, 0.01f)

        // Intermediate emission with no new peak-driven rate sample preserves last known reading
        val emptyPayload = Metrics.newBuilder().build()
        val second = mapper.map(emptyPayload, nowMs = 1_500L)
        assertEquals(74.0f, second.pulseBpm!!, 0.01f)
        assertEquals(91.0f, second.pulseConfidence, 0.01f)

        // Session reset clears all retained vitals immediately
        mapper.reset()
        val afterReset = mapper.map(emptyPayload, nowMs = 2_000L)
        assertNull(afterReset.pulseBpm)
        assertNull(afterReset.breathingRpm)
        assertNull(afterReset.hrvRmssdMs)
    }
}
