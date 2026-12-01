package com.example.security

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

data class NetworkAuditEvent(
    val id: Long = nextEventId(),
    val timestamp: Long = System.currentTimeMillis(),
    val caller: String,
    val destination: String,
    val wasBlocked: Boolean,
    val policyReason: String,
    val internetMode: String = "ASK",
    val approvalDecision: String = if (wasBlocked) "BLOCKED" else "ALLOWED",
    val outcome: String = if (wasBlocked) "BLOCKED" else "COMPLETED",
    val durationMs: Long = 0L,
    val bytesTransferred: Long = 0L,
    val containsSensitiveData: Boolean = false
) {
    companion object {
        private val idSeq = AtomicLong(System.currentTimeMillis() * 1000L)
        fun nextEventId(): Long = idSeq.incrementAndGet()
    }
}

object NetworkAuditTracker {

    private val _events = MutableStateFlow<List<NetworkAuditEvent>>(emptyList())
    val events: StateFlow<List<NetworkAuditEvent>> = _events.asStateFlow()

    private val eventHistory = CopyOnWriteArrayList<NetworkAuditEvent>()

    private val userInfoRegex = Regex("(?i)(https?://)[^/@\\s]+@")
    private val sensitiveParamRegex = Regex(
        "(?i)([?&](?:api_?key|token|access_?token|refresh_?token|id_token|client_secret|authorization|x-api-key|auth|secret|password|private_?key|key|bearer|jwt|credential|session|signature)=)[^&\\s]*"
    )
    private val bearerValueRegex = Regex("(?i)((?:Bearer|Basic)\\s+)[A-Za-z0-9._\\-+/=]+")

    fun recordEvent(
        caller: String,
        destination: String,
        wasBlocked: Boolean,
        policyReason: String,
        internetMode: String = "ASK",
        approvalDecision: String = if (wasBlocked) "BLOCKED" else "ALLOWED",
        outcome: String = if (wasBlocked) "BLOCKED" else "COMPLETED",
        durationMs: Long = 0L,
        bytesTransferred: Long = 0L,
        containsSensitiveData: Boolean = false
    ) {
        val sanitizedDestination = sanitizeDestination(destination)
        val sanitizedReason = sanitizeMessage(policyReason)
        val event = NetworkAuditEvent(
            caller = caller.take(64),
            destination = sanitizedDestination,
            wasBlocked = wasBlocked,
            policyReason = sanitizedReason.take(180),
            internetMode = internetMode,
            approvalDecision = approvalDecision,
            outcome = outcome,
            durationMs = durationMs.coerceAtLeast(0L),
            bytesTransferred = bytesTransferred.coerceAtLeast(0L),
            containsSensitiveData = containsSensitiveData
        )
        eventHistory.add(0, event)
        while (eventHistory.size > 150) {
            eventHistory.removeAt(eventHistory.size - 1)
        }
        val trimmed = eventHistory.take(100)
        _events.update { trimmed }
        try {
            Log.d(
                "NetworkAuditTracker",
                "Recorded [$internetMode/$approvalDecision blocked=$wasBlocked] $caller -> $sanitizedDestination ($sanitizedReason, ${durationMs}ms, ${bytesTransferred}B)"
            )
        } catch (_: Throwable) {
            // Ignored in JVM test environment
        }
    }

    fun sanitizeMessage(raw: String): String {
        val noUserInfo = userInfoRegex.replace(raw.trim(), "$1***@")
        val noParams = sensitiveParamRegex.replace(noUserInfo, "$1***")
        return bearerValueRegex.replace(noParams, "$1***")
    }

    fun sanitizeDestination(raw: String): String {
        val redacted = sanitizeMessage(raw)
        return try {
            val uri = URI(redacted)
            val host = uri.host
            val path = uri.rawPath.orEmpty()
            if (!host.isNullOrBlank()) {
                val portPart = if (uri.port > 0) ":${uri.port}" else ""
                "${uri.scheme ?: "https"}://$host$portPart$path".take(160)
            } else {
                redacted.substringBefore('#').take(160)
            }
        } catch (_: Exception) {
            redacted.substringBefore('?').substringBefore('#').take(160)
        }
    }

    fun getEventsSince(timestamp: Long): List<NetworkAuditEvent> {
        return eventHistory.filter { it.timestamp >= timestamp }
    }

    fun getOutgoingRequestsCountSince(timestamp: Long): Int {
        return eventHistory.count { it.timestamp >= timestamp && !it.wasBlocked }
    }

    fun getBlockedRequestsCountSince(timestamp: Long): Int {
        return eventHistory.count { it.timestamp >= timestamp && it.wasBlocked }
    }

    fun clear() {
        eventHistory.clear()
        _events.value = emptyList()
    }
}
