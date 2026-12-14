# CalmPulse — Contactless Adaptive Breathing & Accessibility Coach

[![Android CI](https://github.com/Sealkeeper/calmpulse-presage-wellbeing/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Sealkeeper/calmpulse-presage-wellbeing/actions/workflows/android-ci.yml)

**CalmPulse** is an Android (Kotlin) accessibility-first wellbeing application powered by the official **Presage SmartSpectra Android SDK (`com.presagetech:smartspectra:3.5.0`)**. Using only a standard front-facing smartphone camera—no wearables, chest straps, or touch sensors—CalmPulse reads real-time **pulse rate**, **breathing rate**, **HRV (RMSSD)**, and **signal confidence** to adapt a guided breathing pacer across visual, voice (TTS / TalkBack), and tactile haptic channels.

- **Interactive State-Machine & Accessibility Companion (GitHub Pages):** https://sealkeeper.github.io/calmpulse-presage-wellbeing/
- **Target Category:** Presage SmartSpectra SDK Challenge: Round Two — *Best Accessibility or Wellbeing Use* & *Best Overall Human-Sensing App*

> **Wellbeing Notice (Non-Diagnostic):** CalmPulse supports everyday mindfulness and relaxation pacing only. It does **not** diagnose, treat, cure, or prevent any medical or mental-health condition and must never be used for clinical decision-making.

---

## Key Capabilities

1. **Real SmartSpectra Android SDK 3.5.0 Integration**
   - Uses `SmartSpectraSdk.shared`, `CameraSelection.Front`, native CameraX `PreviewView` (`sdk.config.previewSurfaceProvider`), and `sdk.config.imageOutputEnabled = false`.
   - Consumes `SmartSpectraConfig.breathingMetrics + SmartSpectraConfig.cardioMetrics` (`PULSE_RATE`, `BREATHING_RATE`, `HRV`, `CHEST_BREATHING`, `ABDOMEN_BREATHING`, `ARTERIAL_PRESSURE_TRACE`) along with `MeasurementWithConfidence.confidence`, `stable`, and `ValidationStatus`.
2. **Adaptive Breathing State Machine (`AdaptivePacingEngine`)**
   - **Elevated pace** (`pulse >= 92 bpm` or `breathing >= 19 rpm`): smoothly transitions at the next cycle boundary to **Physiological Sigh** (2s inhale + 1s top-off + 6s long exhale + 1s rest).
   - **Moderate pace** (`pulse 80–91 bpm` or `breathing 15–18 rpm`): transitions to **4-7-8 Calm** (4s inhale · 7s hold · 8s exhale).
   - **Baseline calm** (`pulse < 80 bpm` & `breathing < 15 rpm`): settles into **Box Breathing** (4s · 4s · 4s · 4s).
   - **Confidence & Staleness Safety Fallback**: during warmup, poor lighting (`confidence < 50%`), or stale signal (`> 12s`), CalmPulse automatically holds on **Gentle 4-6 Pace** (no breath-holds) with plain-language guidance instead of noisy jumps.
   - **Cycle-Boundary Hysteresis**: requires 2 consecutive readings + a 15-second dwell window and only commits switches at the end of a breath cycle so a user is never cut off mid-inhale.
3. **Multimodal Accessibility First (`AccessibilityCueEngine`)**
   - **WCAG AAA Contrast** (`>= 7:1` in standard dark theme; `21:1` in High-Contrast mode) with non-color-only concentric progress arcs and large countdown typography.
   - **Voice Pacer & TalkBack Live Regions**: concise phase announcements and throttled signal-quality guidance.
   - **Eyes-Free Haptic Rhythms**: distinct `VibrationEffect` waveform envelopes for inhale, double-inhale top-off, hold, and exhale.
   - **Reduced-Motion Mode**: replaces continuous ring scaling with a static frame and discrete stepped progress arc for vestibular comfort.
   - **No-Breath-Hold Mode**: automatically converts hold-based protocols into comfortable hold-free breathing cadences.
4. **Consent-First, Zero-Storage Privacy (`PrivacyBoundaryGuard`)**
   - Explicit pre-camera **Informed Consent Dialog** before requesting Android `CAMERA` permission or calling `sdk.start()`.
   - Zero raw video frames or vital readings are saved to disk (`android:allowBackup="false"`, ephemeral volatile RAM buffer only, instant **Stop & Clear** purge).
   - **SDK Telemetry Opt-In (OFF by default)**: `sdk.config.enableTelemetry = false` unless the user checks the explicit opt-in box in the consent dialog.

---

## Setup & Build Instructions

### Prerequisites
- Physical Android device running **Android 9 (API 28)** or newer (`arm64` recommended for live optical sensing).
- Android Studio (with Android SDK Platform **36.1** / Build-Tools **36.1.0**) and **JDK 17**.
- A Presage SmartSpectra API key:
  1. Register free at [https://physiology.presagetech.com/auth/register](https://physiology.presagetech.com/auth/register).
  2. Challenge participants can redeem promo code **`PRESAGEDEV26`** under *Upgrade to Premium -> Add promotion code* for **2 free months of SmartSpectra Premium (`$0.00`, no auto-renewal)**.

### Configure Your API Key (No Secrets Committed)
Copy `local.properties.example` to `local.properties` (gitignored) and add your key:

```properties
smartspectra.apiKey=YOUR_SMARTSPECTRA_API_KEY
```

Alternatively, pass `-PsmartspectraApiKey=...` or set the `SMARTSPECTRA_API_KEY` environment variable before building.

### Build & Test
```bash
# Run all 22 JUnit 4 unit tests (adaptive engine, accessibility, privacy, protobuf mapper)
./gradlew testDebugUnitTest

# Build installable Debug APK
./gradlew assembleDebug

# Install onto a connected Android device via ADB
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Consent & Data Handling Summary

- **Camera Consent:** Camera access is gated behind both an in-app informed consent dialog and Android's runtime `CAMERA` permission.
- **On-Device Storage & Retention:** CalmPulse stores **zero** camera frames, screenshots, or vital readings on device storage or external databases. Ephemeral readings exist solely in a bounded 30-sample RAM ring buffer cleared on pause, stop, or **Stop & Clear**.
- **Third-Party / SDK Telemetry:** Presage SmartSpectra requires authenticated network access for SDK authorization and optional telemetry. CalmPulse sets `sdk.config.enableTelemetry = false` by default. If the user opts in, Presage receives authenticated session summaries and device-readiness diagnostics (no raw video or measured vitals) governed by [Presage's Telemetry & Privacy documentation](https://smartspectra.presagetech.com/docs/telemetry-and-privacy) and [Privacy Policy](https://api.physiology.presagetech.com/privacypolicy).
- **No Optional AI Services:** CalmPulse does not call external LLMs or upload physiological readings to third-party AI APIs.

---

## Repository Structure

```text
app/src/main/java/com/sealkeeper/calmpulse/
├── MainActivity.kt                      # Official SmartSpectraSdk 3.5.0 + Consent + Multimodal UI
├── model/PhysiologySnapshot.kt          # Immutable ephemeral vitals & signal quality model
├── engine/BreathingProtocol.kt          # Box, 4-7-8, Physiological Sigh, and Gentle 4-6 cadences
├── engine/AdaptivePacingEngine.kt       # Hysteresis, cycle-boundary switching, confidence fallback
├── accessibility/AccessibilityCueEngine.kt # WCAG AAA palettes, TalkBack throttling, haptics
├── privacy/PrivacyBoundaryGuard.kt      # Consent gate, telemetry default-OFF, buffer purge, redaction
├── sdk/SmartSpectraMetricsMapper.kt     # Protobuf Metrics -> PhysiologySnapshot mapper
└── ui/BreathingRingView.kt              # High-contrast & reduced-motion accessible breathing ring

app/src/test/java/com/sealkeeper/calmpulse/
├── AdaptivePacingEngineTest.kt          # 9 tests covering protocols, dwell, fallback, hold-free mode
├── AccessibilityCueEngineTest.kt        # 6 tests covering WCAG AAA contrast, haptics, TTS throttling
├── PrivacyBoundaryGuardTest.kt          # 5 tests covering consent gate, purge, secret redaction
└── SmartSpectraMetricsMapperTest.kt     # 2 tests covering real SmartSpectra protobuf payloads

docs/index.html                          # Interactive GitHub Pages companion & accessibility simulator
```

## License

MIT License — see [LICENSE](LICENSE). The Presage SmartSpectra SDK itself is distributed by Presage Technologies under its proprietary SDK license.
