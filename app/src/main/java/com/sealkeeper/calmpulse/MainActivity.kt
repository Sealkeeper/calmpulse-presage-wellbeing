package com.sealkeeper.calmpulse

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.presagetech.smartspectra.CameraSelection
import com.presagetech.smartspectra.ProcessingStatus
import com.presagetech.smartspectra.SmartSpectraConfig
import com.presagetech.smartspectra.SmartSpectraSdk
import com.presagetech.smartspectra.ValidationStatus
import com.sealkeeper.calmpulse.accessibility.AccessibilityCueEngine
import com.sealkeeper.calmpulse.accessibility.AccessibilitySettings
import com.sealkeeper.calmpulse.accessibility.HapticPattern
import com.sealkeeper.calmpulse.engine.AdaptivePacingEngine
import com.sealkeeper.calmpulse.model.SignalQuality
import com.sealkeeper.calmpulse.privacy.PrivacyBoundaryGuard
import com.sealkeeper.calmpulse.sdk.SmartSpectraMetricsMapper
import com.sealkeeper.calmpulse.ui.BreathingRingView
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * CalmPulse — Contactless Adaptive Relaxation & Accessible Breathing Coach
 * powered by the official Presage SmartSpectra Android SDK (3.5.0).
 */
class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private val sdk by lazy { SmartSpectraSdk.shared }
    private val pacingEngine = AdaptivePacingEngine()
    private val cueEngine = AccessibilityCueEngine()
    private val privacyGuard = PrivacyBoundaryGuard()
    private val metricsMapper = SmartSpectraMetricsMapper()

    private var accessibilitySettings = AccessibilitySettings()
    private var latestValidationStatus: ValidationStatus? = null
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false
    private var pacerLoopJob: Job? = null

    private lateinit var rootContainer: LinearLayout
    private lateinit var previewView: PreviewView
    private lateinit var breathingRingView: BreathingRingView
    private lateinit var statusPill: TextView
    private lateinit var qualityBanner: TextView
    private lateinit var nudgeBanner: TextView
    private lateinit var pulseValueText: TextView
    private lateinit var breathingValueText: TextView
    private lateinit var hrvValueText: TextView
    private lateinit var protocolSummaryText: TextView
    private lateinit var toggleSessionButton: Button
    private lateinit var stopPurgeButton: Button

    private lateinit var highContrastChip: Button
    private lateinit var voiceChip: Button
    private lateinit var hapticChip: Button
    private lateinit var reducedMotionChip: Button
    private lateinit var noHoldChip: Button

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            beginSmartSpectraSession()
        } else {
            statusPill.text = "Camera permission needed for live pacing"
            qualityBanner.text = "Grant camera access to enable contactless pulse and breathing sensing."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        tts = TextToSpeech(this, this)

        configureSdkDefaults()
        buildAccessibleUi()
        bindSmartSpectraObservers()
        applyPalette()
        renderPacingState()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val langResult = tts?.setLanguage(Locale.US)
            ttsReady = langResult != TextToSpeech.LANG_MISSING_DATA &&
                langResult != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onPause() {
        super.onPause()
        stopPacerLoop()
        lifecycleScope.launch {
            when (sdk.processingStatus.value) {
                ProcessingStatus.RUNNING,
                ProcessingStatus.STARTING,
                ProcessingStatus.STOPPING,
                -> runCatching { sdk.stop() }
                else -> Unit
            }
        }
    }

    override fun onDestroy() {
        stopPacerLoop()
        privacyGuard.purgeEphemeralSession()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun configureSdkDefaults() {
        sdk.config.apiKey = BuildConfig.SMARTSPECTRA_API_KEY
        sdk.config.imageOutputEnabled = false
        sdk.config.enableTelemetry = privacyGuard.consentRecord().allowSdkTelemetry
        sdk.useCamera(CameraSelection.Front)
        sdk.config.requestedMetrics =
            SmartSpectraConfig.breathingMetrics + SmartSpectraConfig.cardioMetrics
    }

    private fun bindSmartSpectraObservers() {
        sdk.processingStatus.observe(this) { status ->
            when (status) {
                ProcessingStatus.IDLE -> {
                    statusPill.text = "Idle · Local RAM only"
                    toggleSessionButton.text = "Start Calm Session"
                    toggleSessionButton.isEnabled = true
                }
                ProcessingStatus.STARTING -> {
                    statusPill.text = "Starting camera..."
                    toggleSessionButton.text = "Starting..."
                    toggleSessionButton.isEnabled = false
                }
                ProcessingStatus.RUNNING -> {
                    statusPill.text = "Live SmartSpectra Sensing"
                    toggleSessionButton.text = "Pause Session"
                    toggleSessionButton.isEnabled = true
                }
                ProcessingStatus.STOPPING -> {
                    statusPill.text = "Stopping..."
                    toggleSessionButton.isEnabled = false
                }
                ProcessingStatus.ERROR -> {
                    toggleSessionButton.text = "Retry Session"
                    toggleSessionButton.isEnabled = true
                }
                null -> Unit
            }
        }

        sdk.validationStatus.observe(this) { validation ->
            latestValidationStatus = validation
            val hint = validation?.hint?.takeIf { it.isNotBlank() }
            if (hint != null) {
                qualityBanner.text = hint
            }
        }

        sdk.error.observe(this) { error ->
            if (error != null) {
                val safeMsg = privacyGuard.redactSecrets(
                    error.message ?: "SmartSpectra session error",
                    BuildConfig.SMARTSPECTRA_API_KEY,
                )
                statusPill.text = "Error: $safeMsg"
            }
        }

        sdk.metrics.observe(this) { metrics ->
            if (metrics == null || !privacyGuard.consentRecord().isCaptureAuthorized()) return@observe

            val nowMs = SystemClock.elapsedRealtime()
            val snapshot = metricsMapper.map(metrics, latestValidationStatus, nowMs)
            privacyGuard.recordEphemeralSnapshot(snapshot)

            pulseValueText.text = snapshot.pulseBpm?.let {
                "${it.roundToInt()} bpm (${snapshot.pulseConfidence.roundToInt()}%)"
            } ?: "-- bpm"

            breathingValueText.text = snapshot.breathingRpm?.let {
                "${it.roundToInt()} rpm (${snapshot.breathingConfidence.roundToInt()}%)"
            } ?: "-- rpm"

            hrvValueText.text = snapshot.hrvRmssdMs?.let {
                "${(it * 10.0).roundToInt() / 10.0} ms"
            } ?: "-- ms"

            val state = pacingEngine.onSnapshot(snapshot)
            cueEngine.maybeQualityAnnouncement(state, nowMs, accessibilitySettings)?.let { msg ->
                qualityBanner.text = msg
                if (accessibilitySettings.voicePacerEnabled) {
                    speakText(msg)
                }
            }
            renderPacingState()
        }
    }

    private fun handleToggleSession() {
        when (sdk.processingStatus.value) {
            ProcessingStatus.RUNNING -> {
                stopPacerLoop()
                lifecycleScope.launch { runCatching { sdk.stop() } }
            }
            ProcessingStatus.STARTING, ProcessingStatus.STOPPING -> Unit
            else -> {
                if (!privacyGuard.consentRecord().isCaptureAuthorized()) {
                    showConsentDialog()
                } else {
                    ensureCameraPermissionAndStart()
                }
            }
        }
    }

    private fun showConsentDialog() {
        val checkbox = CheckBox(this).apply {
            text = getString(R.string.consent_telemetry_checkbox)
            isChecked = privacyGuard.consentRecord().allowSdkTelemetry
            setPadding(dp(8), dp(12), dp(8), dp(4))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.consent_body)
                textSize = 14f
            })
            addView(checkbox)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.consent_title)
            .setView(content)
            .setPositiveButton(R.string.consent_accept) { _, _ ->
                privacyGuard.grantConsent(
                    allowSdkTelemetry = checkbox.isChecked,
                    nowMs = SystemClock.elapsedRealtime(),
                )
                sdk.config.enableTelemetry = checkbox.isChecked
                ensureCameraPermissionAndStart()
            }
            .setNegativeButton(R.string.consent_decline, null)
            .show()
    }

    private fun ensureCameraPermissionAndStart() {
        if (!privacyGuard.isApiKeyConfigured(BuildConfig.SMARTSPECTRA_API_KEY)) {
            statusPill.text = "API key missing — set smartspectra.apiKey in local.properties"
            qualityBanner.text =
                "Add your Presage SmartSpectra API key in local.properties to unlock live camera vitals. " +
                "Gentle 4-6 breathing pacer is running locally."
            startPacerLoop()
            return
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        beginSmartSpectraSession()
    }

    private fun beginSmartSpectraSession() {
        privacyGuard.requireCaptureAuthorized()
        metricsMapper.reset()
        pacingEngine.reset()
        pacingEngine.setNoBreathHoldMode(accessibilitySettings.noBreathHoldMode)
        cueEngine.reset()
        startPacerLoop()

        lifecycleScope.launch {
            runCatching { sdk.start() }
                .onFailure { err ->
                    val safeMsg = privacyGuard.redactSecrets(
                        err.message ?: "Unable to start SmartSpectra",
                        BuildConfig.SMARTSPECTRA_API_KEY,
                    )
                    statusPill.text = "Error: $safeMsg"
                }
        }
    }

    private fun stopAndPurgeSession() {
        stopPacerLoop()
        lifecycleScope.launch {
            runCatching { sdk.stop() }
        }
        metricsMapper.reset()
        pacingEngine.reset()
        cueEngine.reset()
        privacyGuard.purgeEphemeralSession()
        pulseValueText.text = "-- bpm"
        breathingValueText.text = "-- rpm"
        hrvValueText.text = "-- ms"
        statusPill.text = "Stopped · Ephemeral buffer purged"
        nudgeBanner.visibility = View.GONE
        renderPacingState()
    }

    private fun startPacerLoop() {
        stopPacerLoop()
        pacerLoopJob = lifecycleScope.launch {
            var lastTick = SystemClock.elapsedRealtime()
            while (isActive) {
                val frameIntervalMs = if (accessibilitySettings.reducedMotionMode) 250L else 50L
                delay(frameIntervalMs)
                val now = SystemClock.elapsedRealtime()
                val delta = (now - lastTick).coerceAtLeast(0L)
                lastTick = now

                val phaseChanged = pacingEngine.advance(delta, now)
                val state = pacingEngine.currentState()
                if (phaseChanged) {
                    val cue = cueEngine.onPhaseTransition(state, accessibilitySettings)
                    if (cue.spokenText.isNotEmpty()) {
                        speakText(cue.spokenText)
                    }
                    cue.hapticPattern?.let { triggerHaptic(it) }
                }
                renderPacingState()
            }
        }
    }

    private fun stopPacerLoop() {
        pacerLoopJob?.cancel()
        pacerLoopJob = null
    }

    private fun renderPacingState() {
        val state = pacingEngine.currentState()
        val palette = cueEngine.paletteFor(accessibilitySettings)
        val desc = cueEngine.ringContentDescription(state)

        breathingRingView.render(
            pacingState = state,
            visualPalette = palette,
            reducedMotionMode = accessibilitySettings.reducedMotionMode,
            accessibleDescription = desc,
        )

        protocolSummaryText.text =
            "${state.activeProtocol.displayName} · ${state.activeProtocol.cadenceSummary}"

        if (state.tensionNudge != null) {
            nudgeBanner.text = state.tensionNudge
            nudgeBanner.visibility = View.VISIBLE
        } else {
            nudgeBanner.visibility = View.GONE
        }

        if (state.signalQuality != SignalQuality.GOOD && state.qualityGuidance != null) {
            qualityBanner.text = state.qualityGuidance
        } else if (state.signalQuality == SignalQuality.GOOD) {
            qualityBanner.text = "Signal locked · Wellness pacing active (non-diagnostic)"
        }
    }

    private fun speakText(text: String) {
        if (!ttsReady || !accessibilitySettings.voicePacerEnabled || text.isBlank()) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "calmpulse_cue")
    }

    @Suppress("DEPRECATION")
    private fun triggerHaptic(pattern: HapticPattern) {
        if (!accessibilitySettings.hapticRhythmEnabled) return
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (vibrator?.hasVibrator() == true) {
            val effect = VibrationEffect.createWaveform(pattern.timingsMs, pattern.amplitudes, -1)
            vibrator.vibrate(effect)
        }
    }

    private fun applyPalette() {
        val p = cueEngine.paletteFor(accessibilitySettings)
        rootContainer.setBackgroundColor(p.backgroundArgb)
        statusPill.setTextColor(p.primaryTextArgb)
        qualityBanner.setTextColor(p.secondaryTextArgb)
        protocolSummaryText.setTextColor(p.secondaryTextArgb)
        nudgeBanner.setTextColor(p.alertAccentArgb)
        pulseValueText.setTextColor(p.primaryTextArgb)
        breathingValueText.setTextColor(p.primaryTextArgb)
        hrvValueText.setTextColor(p.primaryTextArgb)

        styleToggleChip(highContrastChip, accessibilitySettings.highContrastMode, p.surfaceArgb, p.primaryTextArgb)
        styleToggleChip(voiceChip, accessibilitySettings.voicePacerEnabled, p.surfaceArgb, p.primaryTextArgb)
        styleToggleChip(hapticChip, accessibilitySettings.hapticRhythmEnabled, p.surfaceArgb, p.primaryTextArgb)
        styleToggleChip(reducedMotionChip, accessibilitySettings.reducedMotionMode, p.surfaceArgb, p.primaryTextArgb)
        styleToggleChip(noHoldChip, accessibilitySettings.noBreathHoldMode, p.surfaceArgb, p.primaryTextArgb)
        renderPacingState()
    }

    private fun styleToggleChip(button: Button, active: Boolean, surfaceArgb: Int, textArgb: Int) {
        button.background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(if (active) 0xFF0EA5E9.toInt() else surfaceArgb)
            setStroke(dp(1), if (active) Color.WHITE else 0x66FFFFFF)
        }
        button.setTextColor(if (active) Color.BLACK else textArgb)
    }

    private fun buildAccessibleUi() {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
        }
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        scroll.addView(rootContainer)

        val headerTitle = TextView(this).apply {
            text = "CalmPulse"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        statusPill = TextView(this).apply {
            text = "Idle · Consent required before camera start"
            textSize = 13f
            setPadding(0, dp(4), 0, dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        rootContainer.addView(headerTitle)
        rootContainer.addView(statusPill)

        // Compact native CameraX preview surface (zero frames saved to disk)
        val previewFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)).apply {
                bottomMargin = dp(12)
            }
        }
        previewView = PreviewView(this).apply {
            contentDescription = "Front camera alignment preview for contactless SmartSpectra sensing"
            setBackgroundColor(Color.BLACK)
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        sdk.config.previewSurfaceProvider = previewView.surfaceProvider
        previewFrame.addView(
            previewView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        rootContainer.addView(previewFrame)

        // Primary Adaptive Breathing Ring
        breathingRingView = BreathingRingView(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        rootContainer.addView(
            breathingRingView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(235)).apply {
                bottomMargin = dp(8)
            },
        )

        protocolSummaryText = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, dp(6))
        }
        rootContainer.addView(protocolSummaryText)

        nudgeBanner = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setPadding(dp(8), dp(6), dp(8), dp(6))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        rootContainer.addView(nudgeBanner)

        qualityBanner = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            setPadding(dp(8), dp(4), dp(8), dp(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        rootContainer.addView(qualityBanner)

        // Live Vitals Row (Pulse, Breathing, HRV)
        val vitalsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        pulseValueText = createVitalValueText()
        breathingValueText = createVitalValueText()
        hrvValueText = createVitalValueText()
        vitalsRow.addView(createVitalColumn("Pulse", pulseValueText), weightedRowParams())
        vitalsRow.addView(createVitalColumn("Breathing", breathingValueText), weightedRowParams())
        vitalsRow.addView(createVitalColumn("HRV RMSSD", hrvValueText), weightedRowParams())
        rootContainer.addView(vitalsRow)

        // Primary Controls (48dp+ touch targets)
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        toggleSessionButton = Button(this).apply {
            text = "Start Calm Session"
            isAllCaps = false
            minHeight = dp(52)
            setOnClickListener { handleToggleSession() }
        }
        stopPurgeButton = Button(this).apply {
            text = "Stop & Clear"
            isAllCaps = false
            minHeight = dp(52)
            setOnClickListener { stopAndPurgeSession() }
        }
        actionRow.addView(toggleSessionButton, weightedRowParams(endMargin = dp(8)))
        actionRow.addView(stopPurgeButton, weightedRowParams())
        rootContainer.addView(actionRow)

        // Accessibility Toggles
        val a11yRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        highContrastChip = createToggleChip("High Contrast") {
            accessibilitySettings = accessibilitySettings.copy(highContrastMode = !accessibilitySettings.highContrastMode)
            applyPalette()
        }
        voiceChip = createToggleChip("Voice Pacer") {
            accessibilitySettings = accessibilitySettings.copy(voicePacerEnabled = !accessibilitySettings.voicePacerEnabled)
            applyPalette()
        }
        hapticChip = createToggleChip("Haptics") {
            accessibilitySettings = accessibilitySettings.copy(hapticRhythmEnabled = !accessibilitySettings.hapticRhythmEnabled)
            applyPalette()
        }
        a11yRow1.addView(highContrastChip, weightedRowParams(endMargin = dp(6)))
        a11yRow1.addView(voiceChip, weightedRowParams(endMargin = dp(6)))
        a11yRow1.addView(hapticChip, weightedRowParams())
        rootContainer.addView(a11yRow1)

        val a11yRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        reducedMotionChip = createToggleChip("Reduced Motion") {
            accessibilitySettings = accessibilitySettings.copy(reducedMotionMode = !accessibilitySettings.reducedMotionMode)
            applyPalette()
        }
        noHoldChip = createToggleChip("No Breath-Hold") {
            val next = !accessibilitySettings.noBreathHoldMode
            accessibilitySettings = accessibilitySettings.copy(noBreathHoldMode = next)
            pacingEngine.setNoBreathHoldMode(next)
            applyPalette()
        }
        a11yRow2.addView(reducedMotionChip, weightedRowParams(endMargin = dp(6)))
        a11yRow2.addView(noHoldChip, weightedRowParams())
        rootContainer.addView(a11yRow2)

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(dp(16) + bars.left, dp(16) + bars.top, dp(16) + bars.right, dp(24) + bars.bottom)
            insets
        }

        setContentView(scroll)
        ViewCompat.requestApplyInsets(rootContainer)
    }

    private fun createVitalValueText(): TextView = TextView(this).apply {
        text = "--"
        textSize = 16f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        gravity = Gravity.CENTER
    }

    private fun createVitalColumn(label: String, valueView: TextView): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(8), dp(6), dp(8))
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 12f
                setTextColor(0xFF94A3B8.toInt())
                gravity = Gravity.CENTER
            })
            addView(valueView)
        }

    private fun createToggleChip(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        minHeight = dp(48)
        setOnClickListener { onClick() }
    }

    private fun weightedRowParams(endMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = endMargin
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
