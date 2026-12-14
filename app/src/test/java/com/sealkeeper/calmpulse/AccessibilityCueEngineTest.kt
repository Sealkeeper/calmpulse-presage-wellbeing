package com.sealkeeper.calmpulse

import com.sealkeeper.calmpulse.accessibility.AccessibilityCueEngine
import com.sealkeeper.calmpulse.accessibility.AccessibilitySettings
import com.sealkeeper.calmpulse.engine.AdaptivePacingEngine
import com.sealkeeper.calmpulse.engine.BreathPhase
import com.sealkeeper.calmpulse.model.PhysiologySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityCueEngineTest {

    @Test
    fun bothStandardAndHighContrastPalettesExceedWcagAaaContrast() {
        val cues = AccessibilityCueEngine()

        val standard = cues.paletteFor(AccessibilitySettings(highContrastMode = false))
        val standardRatio = AccessibilityCueEngine.contrastRatio(
            standard.primaryTextArgb,
            standard.backgroundArgb,
        )
        assertTrue("Standard primary text must meet WCAG AAA (>= 7.0), got $standardRatio", standardRatio >= 7.0)

        val highContrast = cues.paletteFor(AccessibilitySettings(highContrastMode = true))
        val hcRatio = AccessibilityCueEngine.contrastRatio(
            highContrast.primaryTextArgb,
            highContrast.backgroundArgb,
        )
        assertTrue("High-contrast mode must hit 21:1 white-on-black, got $hcRatio", hcRatio >= 20.9)
    }

    @Test
    fun distinctHapticRhythmsGeneratedPerPhaseAndDisabledWhenToggledOff() {
        val cues = AccessibilityCueEngine()
        val enabled = AccessibilitySettings(hapticRhythmEnabled = true)
        val disabled = AccessibilitySettings(hapticRhythmEnabled = false)

        val inhale = cues.hapticForPhase(BreathPhase.INHALE, enabled)
        val topOff = cues.hapticForPhase(BreathPhase.TOP_OFF_INHALE, enabled)
        val exhale = cues.hapticForPhase(BreathPhase.EXHALE, enabled)

        assertNotNull(inhale)
        assertNotNull(topOff)
        assertNotNull(exhale)
        assertEquals(inhale!!.timingsMs.size, inhale.amplitudes.size)
        assertTrue(inhale.amplitudes.last() > exhale!!.amplitudes.last())
        assertNull(cues.hapticForPhase(BreathPhase.INHALE, disabled))
    }

    @Test
    fun phaseTransitionRespectsVoiceToggleAndGeneratesLiveRegionText() {
        val engine = AdaptivePacingEngine()
        val cues = AccessibilityCueEngine()

        val withVoice = cues.onPhaseTransition(
            engine.currentState(),
            AccessibilitySettings(voicePacerEnabled = true),
        )
        assertTrue(withVoice.spokenText.contains("Breathe in gently"))
        assertTrue(withVoice.liveRegionText.contains("Inhale"))

        val muted = cues.onPhaseTransition(
            engine.currentState(),
            AccessibilitySettings(voicePacerEnabled = false),
        )
        assertEquals("", muted.spokenText)
        assertTrue(muted.liveRegionText.contains("Inhale"))
    }

    @Test
    fun qualityAnnouncementsAreThrottledToPreventTalkBackSpam() {
        val engine = AdaptivePacingEngine()
        val cues = AccessibilityCueEngine(qualityAnnouncementCooldownMs = 10_000L)
        val settings = AccessibilitySettings(voicePacerEnabled = true)

        val lowState = engine.onSnapshot(
            PhysiologySnapshot(pulseBpm = 90f, pulseConfidence = 20f, timestampMs = 1_000L),
        )

        val first = cues.maybeQualityAnnouncement(lowState, nowMs = 1_000L, settings = settings)
        val tooSoon = cues.maybeQualityAnnouncement(lowState, nowMs = 4_000L, settings = settings)
        val afterCooldown = cues.maybeQualityAnnouncement(lowState, nowMs = 12_000L, settings = settings)

        assertNotNull(first)
        assertNull(tooSoon)
        assertNotNull(afterCooldown)
    }

    @Test
    fun recoveryToGoodSignalAnnouncesSignalLockOnce() {
        val engine = AdaptivePacingEngine()
        val cues = AccessibilityCueEngine()
        val settings = AccessibilitySettings(voicePacerEnabled = true)

        val lowState = engine.onSnapshot(
            PhysiologySnapshot(pulseBpm = 90f, pulseConfidence = 20f, timestampMs = 1_000L),
        )
        assertNotNull(cues.maybeQualityAnnouncement(lowState, nowMs = 1_000L, settings = settings))

        val goodState = engine.onSnapshot(
            PhysiologySnapshot(pulseBpm = 72f, pulseConfidence = 90f, timestampMs = 5_000L),
        )
        val recovered = cues.maybeQualityAnnouncement(goodState, nowMs = 5_000L, settings = settings)
        val repeated = cues.maybeQualityAnnouncement(goodState, nowMs = 6_000L, settings = settings)

        assertNotNull(recovered)
        assertTrue(recovered!!.contains("Signal locked"))
        assertNull(repeated)
    }

    @Test
    fun contentDescriptionReflectsHoldFreeAccessibilityMode() {
        val engine = AdaptivePacingEngine()
        engine.setNoBreathHoldMode(true)
        val cues = AccessibilityCueEngine()

        val description = cues.ringContentDescription(engine.currentState())
        assertTrue(description.contains("Hold-free mode"))
        assertTrue(description.contains("Inhale"))
    }
}
