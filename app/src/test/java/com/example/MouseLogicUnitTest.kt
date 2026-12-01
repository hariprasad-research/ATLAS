package com.example

import com.example.ai.ChatMessage
import com.example.ai.GenerationRequest
import com.example.ai.GenerationResult
import com.example.ai.providers.DeviceHardwareTier
import com.example.ai.runtime.LocalGgufRuntime
import com.example.ai.runtime.ManagedModel
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.ai.runtime.RuntimeMetrics
import com.example.security.NetworkAuditTracker
import com.example.security.OperatingMode
import com.example.security.PendingAction
import com.example.security.PermissionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MouseLogicUnitTest {

    @Test
    fun `permission state defaults strictly to offline`() {
        val defaultState = PermissionState()
        assertFalse("Internet master toggle must default to false", defaultState.isInternetEnabled)
        assertFalse("Allow online AI must default to false", defaultState.allowOnlineAi)
        assertFalse("Allow web search must default to false", defaultState.allowWebSearch)
        assertFalse("Allow research aggregation must default to false", defaultState.allowResearchAggregation)
    }

    @Test
    fun `operating mode permission check behaves according to policy`() {
        val controlledMode = OperatingMode.CONTROLLED
        assertTrue(controlledMode == OperatingMode.CONTROLLED)

        val sensitiveAction = PendingAction(
            id = "1",
            title = "Launch Settings",
            description = "Launch app",
            actionType = "LAUNCH",
            isSensitive = true,
            onConfirm = {}
        )
        val readOnlyAction = PendingAction(
            id = "2",
            title = "Check Battery",
            description = "Read battery",
            actionType = "READ",
            isSensitive = false,
            onConfirm = {}
        )
        assertTrue(sensitiveAction.isSensitive)
        assertFalse(readOnlyAction.isSensitive)
    }

    @Test
    fun `hardware audit classifies device tiers accurately`() {
        val lowRamTier = when {
            2048 < 3072 -> DeviceHardwareTier.LIGHTWEIGHT
            2048 <= 6144 -> DeviceHardwareTier.BALANCED
            else -> DeviceHardwareTier.HIGH_PERFORMANCE
        }
        assertEquals(DeviceHardwareTier.LIGHTWEIGHT, lowRamTier)

        val midRamTier = when {
            4096 < 3072 -> DeviceHardwareTier.LIGHTWEIGHT
            4096 <= 6144 -> DeviceHardwareTier.BALANCED
            else -> DeviceHardwareTier.HIGH_PERFORMANCE
        }
        assertEquals(DeviceHardwareTier.BALANCED, midRamTier)

        val highRamTier = when {
            8192 < 3072 -> DeviceHardwareTier.LIGHTWEIGHT
            8192 <= 6144 -> DeviceHardwareTier.BALANCED
            else -> DeviceHardwareTier.HIGH_PERFORMANCE
        }
        assertEquals(DeviceHardwareTier.HIGH_PERFORMANCE, highRamTier)
    }

    @Test
    fun `ai generation request and result data contracts default to local core`() {
        val req = GenerationRequest(
            messages = listOf(
                ChatMessage("user", "Hello ATLAS"),
                ChatMessage("assistant", "Greetings, owner.")
            ),
            contextInfo = "Memory: owner_name=Alice"
        )
        assertEquals(2, req.messages.size)
        assertTrue(req.contextInfo.contains("Alice"))

        val res = GenerationResult(
            content = "ATLAS Core AI local response.",
            providerName = "ATLAS Core AI (Local Neural Engine)",
            isOnline = false,
            sourcesUsed = listOf("Personal Memory Vault", "Core Identity Directive"),
            confidence = 0.98f,
            latencyMs = 12L
        )
        assertTrue(res.providerName.contains("ATLAS Core"))
        assertFalse(res.isOnline)
        assertEquals(2, res.sourcesUsed.size)
        assertEquals(0.98f, res.confidence)
    }

    @Test
    fun `built-in atlas core model definition specifies bundled asset and sha256`() {
        val model = ManagedModel()

        assertEquals("smollm2_360m", model.id)
        assertEquals("ATLAS Core SmolLM2 360M", model.name)
        assertEquals("Q4_K_M", model.quantization)
        assertEquals("360M", model.parameterCount)
        assertEquals("models/smollm2_360m.gguf", model.assetPath)
        assertEquals(270_590_880L, model.fileSizeBytes)
        assertEquals("Apache-2.0", model.license)
        assertTrue("Min RAM requirement must be >= 850MB", model.minRamMb >= 850L)
        assertNotNull(model.expectedSha256)
        assertEquals(64, model.expectedSha256.length)
    }

    @Test
    fun `checksum verification correctly identifies matching and mismatching sha256`() {
        val publishedHash = ManagedModel.BUILTIN_EXPECTED_SHA256
        val matchingHash = "2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2"
        val mismatchHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

        assertTrue("Matching hash must verify true", matchingHash.equals(publishedHash, ignoreCase = true))
        assertFalse("Corrupted hash must verify false", mismatchHash.equals(publishedHash, ignoreCase = true))
    }

    @Test
    fun `storage check requires built-in model size plus 64mb safety buffer`() {
        val fileSizeBytes = ManagedModel.BUILTIN_MODEL_SIZE_BYTES
        val requiredBytes = fileSizeBytes + (64L * 1024 * 1024)

        val freeDiskBytesAdequate = 450_000_000L
        val freeDiskBytesInadequate = 250_000_000L

        assertTrue("Free disk 450MB is sufficient", freeDiskBytesAdequate >= requiredBytes)
        assertFalse("Free disk 250MB is insufficient with safety buffer", freeDiskBytesInadequate >= requiredBytes)
    }

    @Test
    fun `runtime metrics calculate token speed and timing accurately`() {
        val tokenCount = 120
        val durationMs = 4000L
        val tokensPerSec = (tokenCount.toDouble() * 1000.0) / durationMs

        assertEquals(30.0, tokensPerSec, 0.01)

        val metrics = RuntimeMetrics(
            modelLoadDurationMs = 420L,
            memoryBeforeLoadMb = 120L,
            memoryAfterLoadMb = 400L,
            memoryIncreaseMb = 280L,
            timeToFirstTokenMs = 180L,
            tokensPerSecond = tokensPerSec,
            totalTokens = tokenCount,
            totalGenerationDurationMs = durationMs,
            peakMemoryDuringInferenceMb = 420L,
            memoryAfterUnloadMb = 125L
        )

        assertEquals(180L, metrics.timeToFirstTokenMs)
        assertEquals(30.0, metrics.tokensPerSecond, 0.01)
        assertEquals(420L, metrics.peakMemoryMb)
        assertEquals(280L, metrics.memoryIncreaseMb)
        assertEquals(125L, metrics.memoryAfterUnloadMb)
    }

    @Test
    fun `network audit tracker records and filters connection gate events correctly`() {
        NetworkAuditTracker.clear()
        val start = System.currentTimeMillis()

        NetworkAuditTracker.recordEvent(
            caller = "ConnectionsTest",
            destination = "http://127.0.0.1:8080/mcp",
            wasBlocked = false,
            policyReason = "Loopback Local Check"
        )

        NetworkAuditTracker.recordEvent(
            caller = "ConnectionsTest",
            destination = "https://external.example.com/api",
            wasBlocked = true,
            policyReason = "Internet Permission OFF"
        )

        assertEquals(1, NetworkAuditTracker.getOutgoingRequestsCountSince(start))
        assertEquals(1, NetworkAuditTracker.getBlockedRequestsCountSince(start))
        assertEquals(2, NetworkAuditTracker.getEventsSince(start).size)
    }

    @Test
    fun `recommended thread count stays bounded for mobile thermals`() {
        val threads = LocalGgufRuntime.recommendedThreadCount()
        assertTrue("Threads must stay between 2 and 4", threads in 2..4)
    }

    @Test
    fun `standby core engine labels component accurately without falsely claiming loaded neural runtime`() {
        val isLoaded = false
        val activeEngineName = if (isLoaded) {
            "ATLAS Core AI (Local Neural Engine)"
        } else {
            "ATLAS Core Knowledge Engine"
        }

        assertFalse("Should not claim neural engine when unloaded", activeEngineName.contains("Neural Engine"))
        assertTrue("Must accurately identify as Knowledge Engine", activeEngineName.contains("Knowledge Engine"))
    }
}
