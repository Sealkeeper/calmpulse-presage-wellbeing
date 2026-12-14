package com.sealkeeper.calmpulse.privacy

import com.sealkeeper.calmpulse.model.PhysiologySnapshot

data class ConsentRecord(
    val cameraConsentGranted: Boolean = false,
    val nonDiagnosticAcknowledged: Boolean = false,
    val allowSdkTelemetry: Boolean = false,
    val grantedAtMs: Long? = null,
) {
    fun isCaptureAuthorized(): Boolean = cameraConsentGranted && nonDiagnosticAcknowledged
}

/**
 * Enforces CalmPulse's local-only, consent-first privacy boundary:
 * - Blocks camera capture until explicit user consent + non-diagnostic acknowledgment are granted.
 * - Defaults Presage SDK telemetry to OFF (`enableTelemetry = false`) unless user opts in.
 * - Retains zero camera frames and keeps only a bounded volatile ring buffer of recent snapshots
 *   that is wiped immediately on stop/reset.
 * - Redacts API key material from any diagnostic or error messages.
 */
class PrivacyBoundaryGuard(
    private val maxEphemeralSnapshots: Int = 30,
) {
    private var consent: ConsentRecord = ConsentRecord()
    private val ephemeralHistory = ArrayDeque<PhysiologySnapshot>()

    fun consentRecord(): ConsentRecord = consent

    fun grantConsent(
        allowSdkTelemetry: Boolean = false,
        nowMs: Long,
    ): ConsentRecord {
        consent = ConsentRecord(
            cameraConsentGranted = true,
            nonDiagnosticAcknowledged = true,
            allowSdkTelemetry = allowSdkTelemetry,
            grantedAtMs = nowMs,
        )
        return consent
    }

    fun updateTelemetryPreference(allowSdkTelemetry: Boolean): ConsentRecord {
        consent = consent.copy(allowSdkTelemetry = allowSdkTelemetry)
        return consent
    }

    fun revokeConsentAndPurge(): ConsentRecord {
        consent = ConsentRecord()
        purgeEphemeralSession()
        return consent
    }

    fun requireCaptureAuthorized() {
        check(consent.isCaptureAuthorized()) {
            "Explicit camera and non-diagnostic wellbeing consent is required before starting capture."
        }
    }

    fun recordEphemeralSnapshot(snapshot: PhysiologySnapshot) {
        requireCaptureAuthorized()
        ephemeralHistory.addLast(snapshot)
        while (ephemeralHistory.size > maxEphemeralSnapshots) {
            ephemeralHistory.removeFirst()
        }
    }

    fun ephemeralSnapshotCount(): Int = ephemeralHistory.size

    fun purgeEphemeralSession() {
        ephemeralHistory.clear()
    }

    fun isApiKeyConfigured(apiKey: String?): Boolean {
        val trimmed = apiKey?.trim().orEmpty()
        return trimmed.isNotEmpty() && !trimmed.equals("YOUR_API_KEY", ignoreCase = true)
    }

    fun redactSecrets(message: String, apiKey: String?): String {
        val secret = apiKey?.trim().orEmpty()
        if (secret.length < 4) return message
        return message.replace(secret, "[REDACTED_API_KEY]")
    }
}
