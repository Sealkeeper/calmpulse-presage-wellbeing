package com.sealkeeper.calmpulse

import com.sealkeeper.calmpulse.engine.AdaptivePacingEngine
import com.sealkeeper.calmpulse.engine.BreathPhase
import com.sealkeeper.calmpulse.engine.BreathingProtocol
import com.sealkeeper.calmpulse.model.ArousalBand
import com.sealkeeper.calmpulse.model.PhysiologySnapshot
import com.sealkeeper.calmpulse.model.SignalQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptivePacingEngineTest {

    @Test
    fun startsInCalibratingGentleFallback() {
        val engine = AdaptivePacingEngine()
        val state = engine.currentState()

        assertEquals(BreathingProtocol.GENTLE_FALLBACK, state.activeProtocol)
        assertEquals(SignalQuality.CALIBRATING, state.signalQuality)
        assertEquals(ArousalBand.UNAVAILABLE, state.arousalBand)
        assertEquals(BreathPhase.INHALE, state.phase)
    }

    @Test
    fun elevatedPulseSwitchesToPhysiologicalSighAtCycleBoundaryOnly() {
        val engine = AdaptivePacingEngine()

        // First elevated vote: not yet pending due to hysteresis (requires 2 consecutive votes)
        val afterFirst = engine.onSnapshot(
            PhysiologySnapshot(pulseBpm = 98f, pulseConfidence = 82f, breathingRpm = 20f, breathingConfidence = 75f, timestampMs = 1_000L),
        )
        assertEquals(ArousalBand.ELEVATED, afterFirst.arousalBand)
        assertNull(afterFirst.pendingProtocol)

        // Second elevated vote: schedules PHYSIOLOGICAL_SIGH without cutting mid-breath
        val afterSecond = engine.onSnapshot(
            PhysiologySnapshot(pulseBpm = 97f, pulseConfidence = 85f, breathingRpm = 21f, breathingConfidence = 78f, timestampMs = 2_000L),
        )
        assertEquals(BreathingProtocol.GENTLE_FALLBACK, afterSecond.activeProtocol)
        assertEquals(BreathingProtocol.PHYSIOLOGICAL_SIGH, afterSecond.pendingProtocol)
        assertNotNull(afterSecond.tensionNudge)

        // Mid-cycle advance (5s into 10s Gentle cycle) must NOT switch yet
        engine.advance(5_000L, nowMs = 7_000L)
        assertEquals(BreathingProtocol.GENTLE_FALLBACK, engine.currentState().activeProtocol)
        assertEquals(BreathPhase.EXHALE, engine.currentState().phase)

        // Complete remaining 5s -> cycle boundary commits PHYSIOLOGICAL_SIGH
        engine.advance(5_000L, nowMs = 12_000L)
        val switched = engine.currentState()
        assertEquals(BreathingProtocol.PHYSIOLOGICAL_SIGH, switched.activeProtocol)
        assertNull(switched.pendingProtocol)
        assertEquals(1, switched.completedCycles)
        assertEquals(BreathPhase.INHALE, switched.phase)
    }

    @Test
    fun moderateReadingSchedulesFourSevenEight() {
        val engine = AdaptivePacingEngine()

        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 84f, pulseConfidence = 72f, breathingRpm = 16f, breathingConfidence = 68f, timestampMs = 1_000L))
        val second = engine.onSnapshot(PhysiologySnapshot(pulseBpm = 85f, pulseConfidence = 76f, breathingRpm = 16f, breathingConfidence = 70f, timestampMs = 2_000L))

        assertEquals(ArousalBand.MODERATE, second.arousalBand)
        assertEquals(BreathingProtocol.FOUR_SEVEN_EIGHT, second.pendingProtocol)

        engine.advance(BreathingProtocol.GENTLE_FALLBACK.totalCycleMs, nowMs = 12_000L)
        assertEquals(BreathingProtocol.FOUR_SEVEN_EIGHT, engine.currentState().activeProtocol)
    }

    @Test
    fun calmReadingSchedulesBoxBreathingAndClearsTensionNudge() {
        val engine = AdaptivePacingEngine()

        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 68f, pulseConfidence = 88f, breathingRpm = 12f, breathingConfidence = 80f, timestampMs = 1_000L))
        val second = engine.onSnapshot(PhysiologySnapshot(pulseBpm = 69f, pulseConfidence = 90f, breathingRpm = 12f, breathingConfidence = 82f, timestampMs = 2_000L))

        assertEquals(ArousalBand.CALM, second.arousalBand)
        assertNull(second.tensionNudge)
        assertEquals(BreathingProtocol.BOX_BREATHING, second.pendingProtocol)
    }

    @Test
    fun lowConfidenceDegradesSafelyToGentleFallbackWithGuidance() {
        val engine = AdaptivePacingEngine()

        // Establish BOX_BREATHING first
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 68f, pulseConfidence = 90f, timestampMs = 1_000L))
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 68f, pulseConfidence = 90f, timestampMs = 2_000L))
        engine.advance(10_000L, nowMs = 12_000L)
        assertEquals(BreathingProtocol.BOX_BREATHING, engine.currentState().activeProtocol)

        // Wait past switch dwell window (15s) and send low-confidence snapshots
        engine.onSnapshot(
            PhysiologySnapshot(
                pulseBpm = 110f,
                pulseConfidence = 22f,
                breathingRpm = 24f,
                breathingConfidence = 15f,
                validationHint = "Too dark",
                timestampMs = 30_000L,
            ),
        )
        val degraded = engine.onSnapshot(
            PhysiologySnapshot(
                pulseBpm = 112f,
                pulseConfidence = 18f,
                breathingRpm = 24f,
                breathingConfidence = 10f,
                validationHint = "Too dark",
                timestampMs = 31_000L,
            ),
        )

        assertEquals(SignalQuality.LOW_CONFIDENCE, degraded.signalQuality)
        assertEquals(ArousalBand.UNAVAILABLE, degraded.arousalBand)
        assertTrue(degraded.qualityGuidance!!.contains("Too dark"))
        assertEquals(BreathingProtocol.GENTLE_FALLBACK, degraded.pendingProtocol)
    }

    @Test
    fun staleSignalAutomaticallyDegradesDuringClockAdvance() {
        val engine = AdaptivePacingEngine()

        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 66f, pulseConfidence = 91f, timestampMs = 1_000L))
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 66f, pulseConfidence = 91f, timestampMs = 2_000L))
        engine.advance(10_000L, nowMs = 12_000L)
        assertEquals(BreathingProtocol.BOX_BREATHING, engine.currentState().activeProtocol)

        // Advance past 12s stale timeout with no new snapshots
        engine.advance(4_000L, nowMs = 16_000L)
        val stale = engine.currentState()
        assertEquals(SignalQuality.STALE, stale.signalQuality)
        assertEquals(BreathingProtocol.GENTLE_FALLBACK, stale.pendingProtocol)
        assertNotNull(stale.qualityGuidance)
    }

    @Test
    fun noBreathHoldAccessibilityModePreventsHoldProtocols() {
        val engine = AdaptivePacingEngine()
        engine.setNoBreathHoldMode(true)

        // Moderate reading would normally pick 4-7-8 (which has a 7s hold)
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 85f, pulseConfidence = 80f, timestampMs = 1_000L))
        val second = engine.onSnapshot(PhysiologySnapshot(pulseBpm = 85f, pulseConfidence = 80f, timestampMs = 2_000L))

        assertEquals(BreathingProtocol.GENTLE_FALLBACK, second.activeProtocol)
        assertNull(second.pendingProtocol)
        assertFalse(second.activeProtocol.hasBreathHold)
    }

    @Test
    fun physiologicalSighExecutesAllFourPhasesInOrder() {
        val engine = AdaptivePacingEngine()
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 99f, pulseConfidence = 85f, timestampMs = 1_000L))
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 99f, pulseConfidence = 85f, timestampMs = 2_000L))
        engine.advance(10_000L, nowMs = 12_000L)

        assertEquals(BreathingProtocol.PHYSIOLOGICAL_SIGH, engine.currentState().activeProtocol)
        assertEquals(BreathPhase.INHALE, engine.currentState().phase)

        assertTrue(engine.advance(2_000L))
        assertEquals(BreathPhase.TOP_OFF_INHALE, engine.currentState().phase)

        assertTrue(engine.advance(1_000L))
        assertEquals(BreathPhase.EXHALE, engine.currentState().phase)

        assertTrue(engine.advance(6_000L))
        assertEquals(BreathPhase.HOLD_OUT, engine.currentState().phase)

        assertTrue(engine.advance(1_000L))
        assertEquals(BreathPhase.INHALE, engine.currentState().phase)
        assertEquals(2, engine.currentState().completedCycles)
    }

    @Test
    fun dwellWindowPreventsRapidProtocolFlapping() {
        val engine = AdaptivePacingEngine()

        // Enter BOX_BREATHING at t = 12_000ms
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 68f, pulseConfidence = 88f, timestampMs = 1_000L))
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 68f, pulseConfidence = 88f, timestampMs = 2_000L))
        engine.advance(10_000L, nowMs = 12_000L)
        assertEquals(BreathingProtocol.BOX_BREATHING, engine.currentState().activeProtocol)

        // Immediately receive 2 moderate readings within 15s dwell window -> should NOT schedule switch yet
        engine.onSnapshot(PhysiologySnapshot(pulseBpm = 85f, pulseConfidence = 88f, timestampMs = 15_000L))
        val blocked = engine.onSnapshot(PhysiologySnapshot(pulseBpm = 85f, pulseConfidence = 88f, timestampMs = 16_000L))
        assertNull(blocked.pendingProtocol)

        // After 15s dwell passes (t >= 27_000ms), switch is permitted
        val allowed = engine.onSnapshot(PhysiologySnapshot(pulseBpm = 85f, pulseConfidence = 88f, timestampMs = 28_000L))
        assertEquals(BreathingProtocol.FOUR_SEVEN_EIGHT, allowed.pendingProtocol)
    }
}
