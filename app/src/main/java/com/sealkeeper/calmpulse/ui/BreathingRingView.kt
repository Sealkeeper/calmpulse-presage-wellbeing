package com.sealkeeper.calmpulse.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import com.sealkeeper.calmpulse.accessibility.VisualPalette
import com.sealkeeper.calmpulse.engine.BreathPhase
import com.sealkeeper.calmpulse.engine.PacingState
import kotlin.math.min

/**
 * Accessible, colorblind-safe breathing pacer canvas.
 * - Standard mode: concentric expanding ring + directional progress arc + high-contrast label & countdown.
 * - Reduced-motion mode: static frame with discrete stepped progress arc (no expanding zoom motion).
 */
class BreathingRingView(context: Context) : View(context) {
    private var state: PacingState? = null
    private var palette: VisualPalette? = null
    private var reducedMotion: Boolean = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val phasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val countdownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private val subtextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }

    private val arcBounds = RectF()

    fun render(
        pacingState: PacingState,
        visualPalette: VisualPalette,
        reducedMotionMode: Boolean,
        accessibleDescription: String,
    ) {
        state = pacingState
        palette = visualPalette
        reducedMotion = reducedMotionMode
        contentDescription = accessibleDescription
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = state ?: return
        val p = palette ?: return

        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = (min(width, height) / 2f) - 24f
        if (maxRadius <= 20f) return

        val activeColor = when (s.phase) {
            BreathPhase.INHALE, BreathPhase.TOP_OFF_INHALE -> p.ringInhaleArgb
            BreathPhase.HOLD_IN, BreathPhase.HOLD_OUT -> p.ringHoldArgb
            BreathPhase.EXHALE -> p.ringExhaleArgb
        }

        // Outer reference track
        trackPaint.color = Color.argb(
            if (p.borderStrokePx > 3f) 210 else 95,
            Color.red(p.secondaryTextArgb),
            Color.green(p.secondaryTextArgb),
            Color.blue(p.secondaryTextArgb),
        )
        trackPaint.strokeWidth = maxOf(10f, p.borderStrokePx * 2.5f)
        canvas.drawCircle(cx, cy, maxRadius, trackPaint)

        // Inner breathing disc (fixed radius in reduced-motion mode)
        val innerScale = if (reducedMotion) 0.72f else s.ringScale
        val innerRadius = maxRadius * innerScale * 0.88f
        fillPaint.color = Color.argb(
            if (p.borderStrokePx > 3f) 55 else 42,
            Color.red(activeColor),
            Color.green(activeColor),
            Color.blue(activeColor),
        )
        canvas.drawCircle(cx, cy, innerRadius, fillPaint)

        // Concentric progress arc (non-color-only geometric progress cue)
        arcPaint.color = activeColor
        arcPaint.strokeWidth = maxOf(12f, p.borderStrokePx * 3f)
        arcBounds.set(cx - maxRadius, cy - maxRadius, cx + maxRadius, cy + maxRadius)
        val sweep = if (reducedMotion) {
            // Discrete 10-step quantization to avoid continuous motion
            (kotlin.math.floor(s.phaseProgress * 10f) / 10f) * 360f
        } else {
            s.phaseProgress * 360f
        }
        canvas.drawArc(arcBounds, -90f, sweep.coerceAtLeast(8f), false, arcPaint)

        // Phase title, countdown number, and protocol label
        phasePaint.color = p.primaryTextArgb
        phasePaint.textSize = maxRadius * 0.25f
        canvas.drawText(s.phase.shortLabel.uppercase(), cx, cy - maxRadius * 0.14f, phasePaint)

        countdownPaint.color = activeColor
        countdownPaint.textSize = maxRadius * 0.42f
        canvas.drawText("${s.remainingSeconds}s", cx, cy + maxRadius * 0.24f, countdownPaint)

        subtextPaint.color = p.secondaryTextArgb
        subtextPaint.textSize = maxRadius * 0.135f
        val subtitle = if (s.pendingProtocol != null) {
            "Next: ${s.pendingProtocol.displayName}"
        } else {
            s.activeProtocol.displayName
        }
        canvas.drawText(subtitle, cx, cy + maxRadius * 0.48f, subtextPaint)
    }
}
