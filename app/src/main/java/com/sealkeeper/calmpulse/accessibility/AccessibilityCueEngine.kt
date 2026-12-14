package com.sealkeeper.calmpulse.accessibility

import com.sealkeeper.calmpulse.engine.BreathPhase
import com.sealkeeper.calmpulse.engine.PacingState
import com.sealkeeper.calmpulse.model.SignalQuality
import kotlin.math.pow

data class AccessibilitySettings(
    val highContrastMode: Boolean = false,
    val reducedMotionMode: Boolean = false,
    val voicePacerEnabled: Boolean = true,
    val hapticRhythmEnabled: Boolean = true,
    val noBreathHoldMode: Boolean = false,
)

/**
 * ARGB color palette designed for WCAG AAA readability (>= 7:1 contrast ratio for primary text).
 */
data class VisualPalette(
    val backgroundArgb: Int,
    val surfaceArgb: Int,
    val primaryTextArgb: Int,
    val secondaryTextArgb: Int,
    val ringInhaleArgb: Int,
    val ringHoldArgb: Int,
    val ringExhaleArgb: Int,
    val alertAccentArgb: Int,
    val borderStrokePx: Float,
)

/**
 * Eyes-free haptic rhythm cue using vibration timings (ms) and amplitudes (0..255).
 */
data class HapticPattern(
    val timingsMs: LongArray,
    val amplitudes: IntArray,
)

data class AccessibilityAnnouncement(
    val spokenText: String,
    val liveRegionText: String,
    val hapticPattern: HapticPattern?,
)

/**
 * Generates WCAG AAA palettes, throttled TalkBack / TTS cues, reduced-motion labels,
 * and tactile haptic rhythms so blind, low-vision, vestibular-sensitive, and eyes-closed
 * users can follow CalmPulse without staring at a screen.
 */
class AccessibilityCueEngine(
    private val qualityAnnouncementCooldownMs: Long = 10_000L,
) {
    private var lastQualityAnnouncementMs: Long = Long.MIN_VALUE
    private var lastAnnouncedQuality: SignalQuality? = null

    fun reset() {
        lastQualityAnnouncementMs = Long.MIN_VALUE
        lastAnnouncedQuality = null
    }

    fun paletteFor(settings: AccessibilitySettings): VisualPalette {
        return if (settings.highContrastMode) {
            VisualPalette(
                backgroundArgb = 0xFF000000.toInt(),
                surfaceArgb = 0xFF0A0A0A.toInt(),
                primaryTextArgb = 0xFFFFFFFF.toInt(),
                secondaryTextArgb = 0xFFFFEA00.toInt(),
                ringInhaleArgb = 0xFF00FFFF.toInt(),
                ringHoldArgb = 0xFFFFEA00.toInt(),
                ringExhaleArgb = 0xFFFFFFFF.toInt(),
                alertAccentArgb = 0xFFFF6D00.toInt(),
                borderStrokePx = 5f,
            )
        } else {
            VisualPalette(
                backgroundArgb = 0xFF060A14.toInt(),
                surfaceArgb = 0xFF10192B.toInt(),
                primaryTextArgb = 0xFFF8FAFC.toInt(),
                secondaryTextArgb = 0xFFCBD5E1.toInt(),
                ringInhaleArgb = 0xFF38BDF8.toInt(),
                ringHoldArgb = 0xFFFBBF24.toInt(),
                ringExhaleArgb = 0xFF34D399.toInt(),
                alertAccentArgb = 0xFFFB7185.toInt(),
                borderStrokePx = 2.5f,
            )
        }
    }

    fun hapticForPhase(phase: BreathPhase, settings: AccessibilitySettings): HapticPattern? {
        if (!settings.hapticRhythmEnabled) return null
        return when (phase) {
            BreathPhase.INHALE -> HapticPattern(
                timingsMs = longArrayOf(0L, 90L, 80L, 140L),
                amplitudes = intArrayOf(0, 90, 0, 175),
            )
            BreathPhase.TOP_OFF_INHALE -> HapticPattern(
                timingsMs = longArrayOf(0L, 65L, 55L, 65L),
                amplitudes = intArrayOf(0, 160, 0, 210),
            )
            BreathPhase.HOLD_IN -> HapticPattern(
                timingsMs = longArrayOf(0L, 55L),
                amplitudes = intArrayOf(0, 75),
            )
            BreathPhase.EXHALE -> HapticPattern(
                timingsMs = longArrayOf(0L, 160L, 70L, 80L),
                amplitudes = intArrayOf(0, 150, 0, 75),
            )
            BreathPhase.HOLD_OUT -> HapticPattern(
                timingsMs = longArrayOf(0L, 45L),
                amplitudes = intArrayOf(0, 60),
            )
        }
    }

    /**
     * Produces a concise voice + TalkBack cue when a breathing phase begins.
     */
    fun onPhaseTransition(
        state: PacingState,
        settings: AccessibilitySettings,
    ): AccessibilityAnnouncement {
        val seconds = (state.phaseDurationMs / 1000L).coerceAtLeast(1L)
        val spoken = "${state.phase.spokenCue}, $seconds seconds."
        val liveRegion = "${state.phase.shortLabel} for $seconds seconds · ${state.activeProtocol.displayName}"
        return AccessibilityAnnouncement(
            spokenText = if (settings.voicePacerEnabled) spoken else "",
            liveRegionText = liveRegion,
            hapticPattern = hapticForPhase(state.phase, settings),
        )
    }

    /**
     * Throttles signal-quality announcements so TalkBack users receive helpful guidance
     * without audio spam during brief lighting changes.
     */
    fun maybeQualityAnnouncement(
        state: PacingState,
        nowMs: Long,
        settings: AccessibilitySettings,
    ): String? {
        if (state.signalQuality == SignalQuality.GOOD) {
            if (lastAnnouncedQuality != null && lastAnnouncedQuality != SignalQuality.GOOD) {
                lastAnnouncedQuality = SignalQuality.GOOD
                lastQualityAnnouncementMs = nowMs
                return if (settings.voicePacerEnabled) {
                    "Signal locked. Adaptive pacing active with ${state.activeProtocol.displayName}."
                } else {
                    null
                }
            }
            return null
        }

        val cooldownElapsed = lastQualityAnnouncementMs == Long.MIN_VALUE ||
            (nowMs - lastQualityAnnouncementMs) >= qualityAnnouncementCooldownMs
        val changed = state.signalQuality != lastAnnouncedQuality

        if (changed || cooldownElapsed) {
            lastAnnouncedQuality = state.signalQuality
            lastQualityAnnouncementMs = nowMs
            return state.qualityGuidance
        }
        return null
    }

    fun ringContentDescription(state: PacingState): String {
        val modeNote = if (state.noBreathHoldMode) "Hold-free mode." else ""
        return "${state.activeProtocol.displayName}. ${state.phase.shortLabel}, ${state.remainingSeconds} seconds left. $modeNote".trim()
    }

    companion object {
        /**
         * Computes WCAG 2.1 contrast ratio between two opaque ARGB colors (1.0 .. 21.0).
         */
        fun contrastRatio(foregroundArgb: Int, backgroundArgb: Int): Double {
            val l1 = relativeLuminance(foregroundArgb)
            val l2 = relativeLuminance(backgroundArgb)
            val lighter = maxOf(l1, l2)
            val darker = minOf(l1, l2)
            return (lighter + 0.05) / (darker + 0.05)
        }

        private fun relativeLuminance(argb: Int): Double {
            fun linearize(channel: Int): Double {
                val s = channel / 255.0
                return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
            }
            val r = linearize((argb ushr 16) and 0xFF)
            val g = linearize((argb ushr 8) and 0xFF)
            val b = linearize(argb and 0xFF)
            return 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
    }
}
