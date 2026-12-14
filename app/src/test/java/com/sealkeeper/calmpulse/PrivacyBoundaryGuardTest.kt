package com.sealkeeper.calmpulse

import com.sealkeeper.calmpulse.model.PhysiologySnapshot
import com.sealkeeper.calmpulse.privacy.PrivacyBoundaryGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyBoundaryGuardTest {

    @Test
    fun defaultsToNoConsentAndTelemetryDisabled() {
        val guard = PrivacyBoundaryGuard()
        val record = guard.consentRecord()

        assertFalse(record.isCaptureAuthorized())
        assertFalse(record.allowSdkTelemetry)
        assertEquals(0, guard.ephemeralSnapshotCount())
    }

    @Test(expected = IllegalStateException::class)
    fun blocksCaptureAndRecordingBeforeExplicitConsent() {
        val guard = PrivacyBoundaryGuard()
        guard.recordEphemeralSnapshot(PhysiologySnapshot(pulseBpm = 70f, timestampMs = 1_000L))
    }

    @Test
    fun allowsEphemeralRecordingAfterConsentAndBoundsRingBuffer() {
        val guard = PrivacyBoundaryGuard(maxEphemeralSnapshots = 3)
        guard.grantConsent(allowSdkTelemetry = false, nowMs = 1_000L)

        assertTrue(guard.consentRecord().isCaptureAuthorized())
        assertFalse(guard.consentRecord().allowSdkTelemetry)

        repeat(5) { idx ->
            guard.recordEphemeralSnapshot(PhysiologySnapshot(pulseBpm = 70f + idx, timestampMs = (idx + 1) * 1_000L))
        }
        assertEquals(3, guard.ephemeralSnapshotCount())
    }

    @Test
    fun purgeAndRevokeImmediatelyClearEphemeralData() {
        val guard = PrivacyBoundaryGuard()
        guard.grantConsent(allowSdkTelemetry = true, nowMs = 1_000L)
        guard.recordEphemeralSnapshot(PhysiologySnapshot(pulseBpm = 75f, timestampMs = 2_000L))
        assertEquals(1, guard.ephemeralSnapshotCount())

        guard.purgeEphemeralSession()
        assertEquals(0, guard.ephemeralSnapshotCount())
        assertTrue(guard.consentRecord().isCaptureAuthorized())

        guard.recordEphemeralSnapshot(PhysiologySnapshot(pulseBpm = 75f, timestampMs = 3_000L))
        guard.revokeConsentAndPurge()
        assertEquals(0, guard.ephemeralSnapshotCount())
        assertFalse(guard.consentRecord().isCaptureAuthorized())
        assertFalse(guard.consentRecord().allowSdkTelemetry)
    }

    @Test
    fun apiKeyValidationAndSecretRedactionNeverLeakKeys() {
        val guard = PrivacyBoundaryGuard()
        assertFalse(guard.isApiKeyConfigured(""))
        assertFalse(guard.isApiKeyConfigured("YOUR_API_KEY"))
        assertTrue(guard.isApiKeyConfigured("psg_demo_key_12345"))

        val redacted = guard.redactSecrets(
            "Auth failed for key psg_demo_key_12345 at endpoint",
            "psg_demo_key_12345",
        )
        assertFalse(redacted.contains("psg_demo_key_12345"))
        assertTrue(redacted.contains("[REDACTED_API_KEY]"))
    }
}
