package com.example.security

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class InternetMode(val label: String, val summary: String) {
    ASK(
        label = "ASK",
        summary = "Prompts before every external web, MCP, or REST request. Approvals are never silently reused."
    ),
    AUTOMATIC(
        label = "AUTOMATIC",
        summary = "Auto-allows non-sensitive READ checks on enabled channels. Still prompts for sensitive uploads or credentials."
    ),
    OFFLINE_ONLY(
        label = "OFFLINE ONLY",
        summary = "Air-gapped mode. Blocks all outgoing external requests immediately."
    )
}

enum class NetworkChannel {
    WEB_SEARCH,
    API_CHANNEL,
    MCP_BRIDGE,
    GENERAL
}

enum class NetworkActionType {
    READ,
    WRITE,
    UPLOAD_SENSITIVE
}

enum class NetworkApprovalDecision {
    APPROVED_ONCE,
    DENIED,
    CANCELLED
}

data class NetworkRequestSpec(
    val requestId: String = UUID.randomUUID().toString(),
    val featureCaller: String,
    val interactionMode: String,
    val purpose: String,
    val url: String,
    val host: String = PermissionGate.extractHost(url),
    val httpMethod: String = "GET",
    val actionType: NetworkActionType = NetworkActionType.READ,
    val dataSentSummary: String = "Request path/query only (no files, memories, or tokens)",
    val containsSensitiveData: Boolean = false,
    val sensitiveDataReasons: List<String> = emptyList(),
    val channel: NetworkChannel = NetworkChannel.GENERAL
)

data class PendingNetworkRequest(
    val spec: NetworkRequestSpec,
    val modeAtRequest: InternetMode,
    val queuedCount: Int = 1,
    val requestedAt: Long = System.currentTimeMillis()
)

data class NetworkAuthorizationGrant(
    val grantId: String = UUID.randomUUID().toString(),
    val boundRequestId: String,
    val boundCaller: String,
    val boundUrl: String,
    val boundHost: String,
    val boundMethod: String,
    val internetMode: InternetMode,
    val approvalLabel: String,
    val containsSensitiveData: Boolean,
    val issuedAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = System.currentTimeMillis() + GRANT_TTL_MS
) {
    companion object {
        const val GRANT_TTL_MS = 60_000L
    }
}

sealed class NetworkAuthorizationOutcome {
    data class Authorized(val grant: NetworkAuthorizationGrant) : NetworkAuthorizationOutcome()
    data class Blocked(
        val reason: String,
        val decisionLabel: String = "BLOCKED"
    ) : NetworkAuthorizationOutcome()
}

data class PermissionState(
    val internetMode: InternetMode = InternetMode.ASK,
    val isInternetEnabled: Boolean = false, // True only when AUTOMATIC mode is active
    val allowOnlineAi: Boolean = false,
    val allowWebSearch: Boolean = false,
    val allowResearchAggregation: Boolean = false,
    val isSafetySimulationMode: Boolean = false
)

object SensitiveDataInspector {
    val sensitiveHeaderNames = setOf(
        "authorization",
        "x-api-key",
        "api-key",
        "cookie",
        "set-cookie",
        "x-auth-token",
        "proxy-authorization"
    )

    private val secretQueryRegex = Regex(
        "(?i)(api_?key|token|access_?token|refresh_?token|id_token|client_secret|secret|password|auth|private_?key|credential|jwt|signature|bearer|session|key)="
    )

    fun evaluate(
        url: String,
        httpMethod: String,
        authType: String = "NONE",
        headers: Map<String, String> = emptyMap(),
        hasAttachmentsOrFiles: Boolean = false,
        hasMemoriesOrProfileData: Boolean = false,
        hasCustomBodyPayload: Boolean = false,
        isIrreversibleOrControlAction: Boolean = false
    ): Pair<Boolean, List<String>> {
        val reasons = mutableListOf<String>()
        val parsed = url.trim().toHttpUrlOrNull()

        if (!authType.equals("NONE", ignoreCase = true) && authType.isNotBlank()) {
            reasons.add("Credential/Auth binding ($authType)")
        }
        if (headers.keys.any { it.lowercase() in sensitiveHeaderNames }) {
            reasons.add("Authorization or API-key header attached")
        }
        if (parsed != null && (parsed.username.isNotEmpty() || parsed.password.isNotEmpty())) {
            reasons.add("Embedded credentials in destination URL")
        }
        if (hasAttachmentsOrFiles) {
            reasons.add("Local file or attachment payload")
        }
        if (hasMemoriesOrProfileData) {
            reasons.add("Personal memories or profile facts")
        }
        if (hasCustomBodyPayload || !httpMethod.equals("GET", ignoreCase = true)) {
            reasons.add("Outbound ${httpMethod.uppercase()} payload transmission")
        }
        if (isIrreversibleOrControlAction) {
            reasons.add("Remote control or state-changing action")
        }
        if (secretQueryRegex.containsMatchIn(url) || (parsed != null && secretQueryRegex.containsMatchIn(parsed.toString()))) {
            reasons.add("Sensitive query parameter detected in URL")
        }

        return Pair(reasons.isNotEmpty(), reasons)
    }
}

class PermissionGate private constructor(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val promptMutex = Mutex()
    private val activeGrants = ConcurrentHashMap<String, NetworkAuthorizationGrant>()
    private val pendingDecisions = ConcurrentHashMap<String, CompletableDeferred<NetworkApprovalDecision>>()
    private val queuedRequestIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    internal var clockMillis: () -> Long = { System.currentTimeMillis() }

    @Volatile
    private var emergencyStopActive: Boolean = false

    fun isEmergencyStopped(): Boolean = emergencyStopActive

    fun setEmergencyStop(engaged: Boolean) {
        emergencyStopActive = engaged
        if (engaged) {
            activeGrants.clear()
            cancelAllPendingWith(NetworkApprovalDecision.CANCELLED)
        }
    }

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<PermissionState> = _state.asStateFlow()

    private val _pendingRequest = MutableStateFlow<PendingNetworkRequest?>(null)
    val pendingRequest: StateFlow<PendingNetworkRequest?> = _pendingRequest.asStateFlow()

    private val _pendingQueueSize = MutableStateFlow(0)
    val pendingQueueSize: StateFlow<Int> = _pendingQueueSize.asStateFlow()

    private fun loadInitialState(): PermissionState {
        val mode = if (prefs.contains(KEY_INTERNET_MODE)) {
            val rawMode = prefs.getString(KEY_INTERNET_MODE, InternetMode.ASK.name)
            InternetMode.entries.firstOrNull { it.name == rawMode } ?: InternetMode.ASK
        } else if (prefs.contains(KEY_INTERNET_ENABLED)) {
            if (prefs.getBoolean(KEY_INTERNET_ENABLED, false)) InternetMode.AUTOMATIC else InternetMode.OFFLINE_ONLY
        } else {
            InternetMode.ASK
        }

        return when (mode) {
            InternetMode.ASK -> PermissionState(
                internetMode = InternetMode.ASK,
                isInternetEnabled = false,
                allowOnlineAi = prefs.getBoolean(KEY_ONLINE_AI, true),
                allowWebSearch = prefs.getBoolean(KEY_WEB_SEARCH, true),
                allowResearchAggregation = prefs.getBoolean(KEY_RESEARCH, true)
            )
            InternetMode.AUTOMATIC -> PermissionState(
                internetMode = InternetMode.AUTOMATIC,
                isInternetEnabled = true,
                allowOnlineAi = prefs.getBoolean(KEY_ONLINE_AI, true),
                allowWebSearch = prefs.getBoolean(KEY_WEB_SEARCH, true),
                allowResearchAggregation = prefs.getBoolean(KEY_RESEARCH, true)
            )
            InternetMode.OFFLINE_ONLY -> PermissionState(
                internetMode = InternetMode.OFFLINE_ONLY,
                isInternetEnabled = false,
                allowOnlineAi = false,
                allowWebSearch = false,
                allowResearchAggregation = false
            )
        }
    }

    fun getInternetMode(): InternetMode = _state.value.internetMode

    fun isInternetEnabled(): Boolean = _state.value.internetMode == InternetMode.AUTOMATIC && _state.value.isInternetEnabled

    fun setInternetMode(mode: InternetMode) {
        val current = _state.value
        val updated = when (mode) {
            InternetMode.ASK -> current.copy(
                internetMode = InternetMode.ASK,
                isInternetEnabled = false,
                allowOnlineAi = if (current.internetMode == InternetMode.OFFLINE_ONLY) true else current.allowOnlineAi,
                allowWebSearch = if (current.internetMode == InternetMode.OFFLINE_ONLY) true else current.allowWebSearch,
                allowResearchAggregation = if (current.internetMode == InternetMode.OFFLINE_ONLY) true else current.allowResearchAggregation
            )
            InternetMode.AUTOMATIC -> current.copy(
                internetMode = InternetMode.AUTOMATIC,
                isInternetEnabled = true,
                allowOnlineAi = if (current.internetMode == InternetMode.OFFLINE_ONLY) true else current.allowOnlineAi,
                allowWebSearch = if (current.internetMode == InternetMode.OFFLINE_ONLY) true else current.allowWebSearch,
                allowResearchAggregation = if (current.internetMode == InternetMode.OFFLINE_ONLY) true else current.allowResearchAggregation
            )
            InternetMode.OFFLINE_ONLY -> {
                activeGrants.clear()
                cancelAllPendingWith(NetworkApprovalDecision.CANCELLED)
                current.copy(
                    internetMode = InternetMode.OFFLINE_ONLY,
                    isInternetEnabled = false,
                    allowOnlineAi = false,
                    allowWebSearch = false,
                    allowResearchAggregation = false
                )
            }
        }
        _state.value = updated
        persistState(updated)
    }

    /**
     * Legacy compatibility helper: maps true -> AUTOMATIC, false -> OFFLINE_ONLY.
     */
    fun setMasterInternetPermission(enabled: Boolean) {
        setInternetMode(if (enabled) InternetMode.AUTOMATIC else InternetMode.OFFLINE_ONLY)
    }

    fun setSubPermission(onlineAi: Boolean? = null, webSearch: Boolean? = null, research: Boolean? = null) {
        if (_state.value.internetMode == InternetMode.OFFLINE_ONLY) return

        val updated = _state.value.copy(
            allowOnlineAi = onlineAi ?: _state.value.allowOnlineAi,
            allowWebSearch = webSearch ?: _state.value.allowWebSearch,
            allowResearchAggregation = research ?: _state.value.allowResearchAggregation
        )
        _state.value = updated
        persistState(updated)
    }

    fun isChannelPermitted(channel: NetworkChannel): Boolean {
        val st = _state.value
        if (st.internetMode == InternetMode.OFFLINE_ONLY) return false
        return when (channel) {
            NetworkChannel.WEB_SEARCH -> st.allowWebSearch
            NetworkChannel.API_CHANNEL -> st.allowOnlineAi
            NetworkChannel.MCP_BRIDGE -> st.allowResearchAggregation
            NetworkChannel.GENERAL -> st.allowOnlineAi || st.allowWebSearch || st.allowResearchAggregation
        }
    }

    /**
     * Synchronous check for direct policy guards: strictly blocks OFFLINE_ONLY and ASK
     * unless switched to AUTOMATIC with channel permitted. Pre-flight dialog requests MUST
     * use [requestAuthorization] instead.
     */
    fun assertNetworkAllowed(
        feature: String,
        destinationUrl: String = "External Network",
        channel: NetworkChannel = NetworkChannel.GENERAL
    ) {
        val st = _state.value
        if (emergencyStopActive) {
            NetworkAuditTracker.recordEvent(
                caller = feature,
                destination = destinationUrl,
                wasBlocked = true,
                policyReason = "Blocked by ATLAS Emergency Stop",
                internetMode = st.internetMode.name,
                approvalDecision = "BLOCKED_EMERGENCY_STOP",
                outcome = "BLOCKED"
            )
            throw SecurityException("ATLAS blocked network call for '$feature': Emergency Stop is engaged.")
        }
        when (st.internetMode) {
            InternetMode.OFFLINE_ONLY -> {
                NetworkAuditTracker.recordEvent(
                    caller = feature,
                    destination = destinationUrl,
                    wasBlocked = true,
                    policyReason = "Internet Mode OFFLINE_ONLY",
                    internetMode = st.internetMode.name,
                    approvalDecision = "BLOCKED_OFFLINE",
                    outcome = "BLOCKED"
                )
                throw SecurityException("ATLAS blocked network call for '$feature': Internet policy is OFFLINE_ONLY.")
            }
            InternetMode.ASK -> {
                NetworkAuditTracker.recordEvent(
                    caller = feature,
                    destination = destinationUrl,
                    wasBlocked = true,
                    policyReason = "Pre-flight ASK authorization required",
                    internetMode = st.internetMode.name,
                    approvalDecision = "BLOCKED_NEEDS_ASK",
                    outcome = "BLOCKED"
                )
                throw SecurityException("ATLAS blocked unapproved network call for '$feature': ASK mode requires per-request dialog approval.")
            }
            InternetMode.AUTOMATIC -> {
                if (!isChannelPermitted(channel)) {
                    NetworkAuditTracker.recordEvent(
                        caller = feature,
                        destination = destinationUrl,
                        wasBlocked = true,
                        policyReason = "Channel ${channel.name} disabled by user",
                        internetMode = st.internetMode.name,
                        approvalDecision = "BLOCKED_CHANNEL",
                        outcome = "BLOCKED"
                    )
                    throw SecurityException("ATLAS blocked network call for '$feature': channel ${channel.name} is disabled.")
                }
                NetworkAuditTracker.recordEvent(
                    caller = feature,
                    destination = destinationUrl,
                    wasBlocked = false,
                    policyReason = "AUTOMATIC policy channel authorized",
                    internetMode = st.internetMode.name,
                    approvalDecision = "AUTO_ALLOWED",
                    outcome = "AUTHORIZED"
                )
            }
        }
    }

    /**
     * Pre-flight authorization workflow used by all live web, MCP, and REST requests.
     * - OFFLINE_ONLY: immediately blocked before any HTTP call.
     * - AUTOMATIC: non-sensitive READ requests on enabled channels receive a single-use grant;
     *              sensitive transmissions or non-READ writes ALWAYS require interactive confirmation.
     * - ASK (default): ALWAYS pauses and waits for user approval via [NetworkApprovalDialog].
     * Grants are bound strictly to one requestId, exact URL/host, and HTTP method and never reused.
     */
    suspend fun requestAuthorization(rawSpec: NetworkRequestSpec): NetworkAuthorizationOutcome {
        val trimmedUrl = rawSpec.url.trim()
        val canonicalUrl = normalizeHttpUrl(trimmedUrl)
        val host = extractHost(trimmedUrl)
        val webChannelBlocked = rawSpec.channel == NetworkChannel.WEB_SEARCH &&
            normalizeWebResearchUrl(trimmedUrl, allowLoopback = isRobolectricRuntime()) == null
        if (!isValidHttpUrl(trimmedUrl) || canonicalUrl == null || host.isBlank() || webChannelBlocked) {
            NetworkAuditTracker.recordEvent(
                caller = rawSpec.featureCaller,
                destination = trimmedUrl,
                wasBlocked = true,
                policyReason = "Invalid, oversized, or SSRF-disallowed HTTP(S) URL rejected",
                internetMode = _state.value.internetMode.name,
                approvalDecision = "BLOCKED_INVALID_URL",
                outcome = "BLOCKED",
                containsSensitiveData = rawSpec.containsSensitiveData
            )
            return NetworkAuthorizationOutcome.Blocked("Invalid or disallowed HTTP/HTTPS destination URL.", "BLOCKED_INVALID_URL")
        }

        // Server-side sensitive evaluation cannot be downgraded by callers
        val (detectedSensitive, detectedReasons) = SensitiveDataInspector.evaluate(
            url = rawSpec.url,
            httpMethod = rawSpec.httpMethod,
            hasCustomBodyPayload = rawSpec.actionType != NetworkActionType.READ
        )
        val plaintextHttpReasons = if (isPlaintextNonLoopbackHttp(canonicalUrl)) {
            listOf("Unencrypted HTTP destination (HTTPS preferred)")
        } else {
            emptyList()
        }
        val mergedSensitive = rawSpec.containsSensitiveData || detectedSensitive || plaintextHttpReasons.isNotEmpty()
        val mergedReasons = (rawSpec.sensitiveDataReasons + detectedReasons + plaintextHttpReasons).distinct()

        val spec = rawSpec.copy(
            url = rawSpec.url.trim(),
            host = host,
            containsSensitiveData = mergedSensitive,
            sensitiveDataReasons = mergedReasons
        )
        val currentState = _state.value
        val mode = currentState.internetMode

        if (emergencyStopActive) {
            NetworkAuditTracker.recordEvent(
                caller = spec.featureCaller,
                destination = spec.url,
                wasBlocked = true,
                policyReason = "Blocked by ATLAS Emergency Stop (${spec.purpose})",
                internetMode = mode.name,
                approvalDecision = "BLOCKED_EMERGENCY_STOP",
                outcome = "BLOCKED",
                containsSensitiveData = spec.containsSensitiveData
            )
            return NetworkAuthorizationOutcome.Blocked(
                reason = "Blocked by ATLAS Emergency Stop. Release Emergency Stop in Core Governance before making network requests.",
                decisionLabel = "BLOCKED_EMERGENCY_STOP"
            )
        }

        if (mode == InternetMode.OFFLINE_ONLY) {
            NetworkAuditTracker.recordEvent(
                caller = spec.featureCaller,
                destination = spec.url,
                wasBlocked = true,
                policyReason = "Blocked by OFFLINE_ONLY policy (${spec.purpose})",
                internetMode = mode.name,
                approvalDecision = "BLOCKED_OFFLINE",
                outcome = "BLOCKED",
                containsSensitiveData = spec.containsSensitiveData
            )
            return NetworkAuthorizationOutcome.Blocked(
                reason = "Blocked by Network Policy (OFFLINE ONLY). Change mode in Settings → Network & Privacy to allow requests.",
                decisionLabel = "BLOCKED_OFFLINE"
            )
        }

        if (!isChannelPermitted(spec.channel)) {
            NetworkAuditTracker.recordEvent(
                caller = spec.featureCaller,
                destination = spec.url,
                wasBlocked = true,
                policyReason = "Channel ${spec.channel.name} disabled in Settings → Network & Privacy",
                internetMode = mode.name,
                approvalDecision = "BLOCKED_CHANNEL",
                outcome = "BLOCKED",
                containsSensitiveData = spec.containsSensitiveData
            )
            return NetworkAuthorizationOutcome.Blocked(
                reason = "Channel ${spec.channel.name} is turned OFF in Settings → Network & Privacy.",
                decisionLabel = "BLOCKED_CHANNEL"
            )
        }

        val requiresPrompt = mode == InternetMode.ASK ||
            spec.containsSensitiveData ||
            spec.actionType != NetworkActionType.READ ||
            !spec.httpMethod.equals("GET", ignoreCase = true)

        if (!requiresPrompt) {
            val grant = issueSingleUseGrant(
                spec = spec,
                mode = mode,
                approvalLabel = "AUTO_ALLOWED_READ"
            )
            NetworkAuditTracker.recordEvent(
                caller = spec.featureCaller,
                destination = spec.url,
                wasBlocked = false,
                policyReason = "AUTOMATIC non-sensitive GET (${spec.purpose})",
                internetMode = mode.name,
                approvalDecision = "AUTO_ALLOWED",
                outcome = "AUTHORIZED",
                containsSensitiveData = false
            )
            return NetworkAuthorizationOutcome.Authorized(grant)
        }

        // Interactive single-request confirmation queue (ASK mode or sensitive transmission)
        queuedRequestIds.add(spec.requestId)
        _pendingQueueSize.value = queuedRequestIds.size
        // Update queued badge count if a dialog is already active
        _pendingRequest.value?.let { active ->
            _pendingRequest.value = active.copy(queuedCount = queuedRequestIds.size)
        }

        val decision = try {
            promptMutex.withLock {
                // Re-check policy if user changed it while queued
                if (_state.value.internetMode == InternetMode.OFFLINE_ONLY) {
                    return@withLock NetworkApprovalDecision.CANCELLED
                }
                val deferred = CompletableDeferred<NetworkApprovalDecision>()
                pendingDecisions[spec.requestId] = deferred
                _pendingRequest.value = PendingNetworkRequest(
                    spec = spec,
                    modeAtRequest = _state.value.internetMode,
                    queuedCount = queuedRequestIds.size.coerceAtLeast(1)
                )
                try {
                    deferred.await()
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    NetworkAuditTracker.recordEvent(
                        caller = spec.featureCaller,
                        destination = spec.url,
                        wasBlocked = true,
                        policyReason = "Caller cancelled in-flight approval request: ${spec.purpose}",
                        internetMode = _state.value.internetMode.name,
                        approvalDecision = "CANCELLED_BY_CALLER",
                        outcome = "CANCELLED",
                        containsSensitiveData = spec.containsSensitiveData
                    )
                    throw ce
                } finally {
                    pendingDecisions.remove(spec.requestId)
                    if (_pendingRequest.value?.spec?.requestId == spec.requestId) {
                        _pendingRequest.value = null
                    }
                }
            }
        } finally {
            queuedRequestIds.remove(spec.requestId)
            _pendingQueueSize.value = queuedRequestIds.size
            _pendingRequest.value?.let { active ->
                _pendingRequest.value = active.copy(queuedCount = queuedRequestIds.size.coerceAtLeast(1))
            }
        }

        val resolvedMode = _state.value.internetMode
        return when (decision) {
            NetworkApprovalDecision.APPROVED_ONCE -> {
                if (resolvedMode == InternetMode.OFFLINE_ONLY || !isChannelPermitted(spec.channel)) {
                    NetworkAuditTracker.recordEvent(
                        caller = spec.featureCaller,
                        destination = spec.url,
                        wasBlocked = true,
                        policyReason = "Policy changed to ${resolvedMode.name}/disabled while awaiting approval",
                        internetMode = resolvedMode.name,
                        approvalDecision = "BLOCKED_POLICY_CHANGED",
                        outcome = "BLOCKED",
                        containsSensitiveData = spec.containsSensitiveData
                    )
                    return NetworkAuthorizationOutcome.Blocked(
                        reason = "Blocked because network policy changed before execution.",
                        decisionLabel = "BLOCKED_POLICY_CHANGED"
                    )
                }
                val approvalTag = if (spec.containsSensitiveData) "APPROVED_SENSITIVE_ONCE" else "APPROVED_ONCE"
                val grant = issueSingleUseGrant(spec, resolvedMode, approvalTag)
                NetworkAuditTracker.recordEvent(
                    caller = spec.featureCaller,
                    destination = spec.url,
                    wasBlocked = false,
                    policyReason = "${spec.purpose} (user approved single request)",
                    internetMode = resolvedMode.name,
                    approvalDecision = approvalTag,
                    outcome = "AUTHORIZED",
                    containsSensitiveData = spec.containsSensitiveData
                )
                NetworkAuthorizationOutcome.Authorized(grant)
            }
            NetworkApprovalDecision.DENIED -> {
                NetworkAuditTracker.recordEvent(
                    caller = spec.featureCaller,
                    destination = spec.url,
                    wasBlocked = true,
                    policyReason = "User denied request: ${spec.purpose}",
                    internetMode = mode.name,
                    approvalDecision = "DENIED_BY_USER",
                    outcome = "DENIED",
                    containsSensitiveData = spec.containsSensitiveData
                )
                NetworkAuthorizationOutcome.Blocked(
                    reason = "Request to ${spec.host} was denied by user.",
                    decisionLabel = "DENIED_BY_USER"
                )
            }
            NetworkApprovalDecision.CANCELLED -> {
                NetworkAuditTracker.recordEvent(
                    caller = spec.featureCaller,
                    destination = spec.url,
                    wasBlocked = true,
                    policyReason = "User cancelled authorization dialog: ${spec.purpose}",
                    internetMode = mode.name,
                    approvalDecision = "CANCELLED_BY_USER",
                    outcome = "CANCELLED",
                    containsSensitiveData = spec.containsSensitiveData
                )
                NetworkAuthorizationOutcome.Blocked(
                    reason = "Request to ${spec.host} was cancelled before execution.",
                    decisionLabel = "CANCELLED_BY_USER"
                )
            }
        }
    }

    fun resolvePendingRequest(requestId: String, decision: NetworkApprovalDecision) {
        pendingDecisions[requestId]?.complete(decision)
        if (_pendingRequest.value?.spec?.requestId == requestId) {
            _pendingRequest.value = null
        }
    }

    private fun cancelAllPendingWith(decision: NetworkApprovalDecision) {
        pendingDecisions.keys.toList().forEach { id ->
            pendingDecisions.remove(id)?.complete(decision)
        }
        _pendingRequest.value = null
    }

    private fun issueSingleUseGrant(
        spec: NetworkRequestSpec,
        mode: InternetMode,
        approvalLabel: String
    ): NetworkAuthorizationGrant {
        val now = clockMillis()
        activeGrants.entries.removeIf { now > it.value.expiresAt }
        val canonicalBoundUrl = normalizeHttpUrl(spec.url) ?: spec.url
        val grant = NetworkAuthorizationGrant(
            boundRequestId = spec.requestId,
            boundCaller = spec.featureCaller,
            boundUrl = canonicalBoundUrl,
            boundHost = spec.host.lowercase(),
            boundMethod = spec.httpMethod.uppercase(),
            internetMode = mode,
            approvalLabel = approvalLabel,
            containsSensitiveData = spec.containsSensitiveData,
            issuedAt = now,
            expiresAt = now + NetworkAuthorizationGrant.GRANT_TTL_MS
        )
        activeGrants[grant.grantId] = grant
        return grant
    }

    /**
     * Atomically consumes a single-use authorization grant. Reusing a grant, letting it expire,
     * tampering with grant fields, or using it for another URL, host, caller, or HTTP method throws [SecurityException].
     */
    fun consumeGrant(
        grant: NetworkAuthorizationGrant,
        targetUrl: String,
        targetMethod: String,
        expectedCaller: String = grant.boundCaller
    ) {
        val stored = activeGrants.remove(grant.grantId)
        val now = clockMillis()
        activeGrants.entries.removeIf { now > it.value.expiresAt }
        val canonicalTargetUrl = normalizeHttpUrl(targetUrl)
        val targetHost = extractHost(targetUrl)

        val isNotExpired = stored != null && now <= stored.expiresAt
        val isValid = stored != null &&
            isNotExpired &&
            canonicalTargetUrl != null &&
            stored.boundRequestId == grant.boundRequestId &&
            stored.boundCaller == grant.boundCaller &&
            stored.boundCaller == expectedCaller &&
            stored.boundUrl == canonicalTargetUrl &&
            stored.boundHost.equals(targetHost, ignoreCase = true) &&
            stored.boundMethod.equals(targetMethod, ignoreCase = true)

        if (!isValid) {
            val reason = when {
                stored == null -> "Single-use grant missing or already consumed (replay blocked)"
                !isNotExpired -> "Single-use grant expired before consumption"
                else -> "Single-use grant rejected due to request scope/caller/host/method mismatch"
            }
            NetworkAuditTracker.recordEvent(
                caller = expectedCaller,
                destination = targetUrl,
                wasBlocked = true,
                policyReason = reason,
                internetMode = _state.value.internetMode.name,
                approvalDecision = if (stored != null && !isNotExpired) "BLOCKED_GRANT_EXPIRED" else "BLOCKED_GRANT_INVALID",
                outcome = "BLOCKED",
                containsSensitiveData = grant.containsSensitiveData
            )
            throw SecurityException("Network approval grant rejected: $reason")
        }
    }

    private fun persistState(state: PermissionState) {
        prefs.edit()
            .putString(KEY_INTERNET_MODE, state.internetMode.name)
            .putBoolean(KEY_INTERNET_ENABLED, state.isInternetEnabled)
            .putBoolean(KEY_ONLINE_AI, state.allowOnlineAi)
            .putBoolean(KEY_WEB_SEARCH, state.allowWebSearch)
            .putBoolean(KEY_RESEARCH, state.allowResearchAggregation)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "mouse_permission_gate"
        private const val KEY_INTERNET_MODE = "internet_mode"
        private const val KEY_INTERNET_ENABLED = "internet_master_enabled"
        private const val KEY_ONLINE_AI = "sub_online_ai"
        private const val KEY_WEB_SEARCH = "sub_web_search"
        private const val KEY_RESEARCH = "sub_research"

        @Volatile
        private var INSTANCE: PermissionGate? = null

        fun getInstance(context: Context): PermissionGate {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PermissionGate(context.applicationContext).also { INSTANCE = it }
            }
        }

        const val MAX_URL_LENGTH = 2048

        private val disallowedMetadataHosts = setOf(
            "169.254.169.254",
            "100.100.100.200",
            "metadata.google.internal",
            "metadata.goog",
            "metadata",
            "instance-data",
            "0.0.0.0",
            "::",
            "[::]"
        )

        private val ipv4LiteralRegex = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")

        fun isRobolectricRuntime(): Boolean {
            return try {
                android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            } catch (_: Throwable) {
                false
            }
        }

        private val numericPartRegex = Regex("""^(?:0x[0-9a-fA-F]+|0[0-7]*|[1-9][0-9]*)$""")

        private fun isNumericOnlyIpv4Like(host: String): Boolean {
            val bare = host.trim().removePrefix("[").removeSuffix("]").lowercase()
            if (bare.isEmpty()) return false
            val parts = bare.split('.')
            if (parts.size !in 1..4) return false
            return parts.all { numericPartRegex.matches(it) }
        }

        fun parseNumericIpv4Address(host: String): InetAddress? {
            val bare = host.trim().removePrefix("[").removeSuffix("]").lowercase()
            if (!isNumericOnlyIpv4Like(bare)) return null
            val parts = bare.split('.')
            val values = parts.map { part ->
                val parsed = when {
                    part.startsWith("0x") -> part.substring(2).toLongOrNull(16)
                    part.length > 1 && part.startsWith("0") -> part.substring(1).toLongOrNull(8)
                    else -> part.toLongOrNull(10)
                } ?: return null
                if (parsed < 0L) return null
                parsed
            }
            val ipv4Long: Long = when (values.size) {
                1 -> {
                    val a = values[0]
                    if (a > 0xFFFFFFFFL) return null
                    a
                }
                2 -> {
                    val (a, b) = values
                    if (a > 255L || b > 0xFFFFFFL) return null
                    (a shl 24) or b
                }
                3 -> {
                    val (a, b, c) = values
                    if (a > 255L || b > 255L || c > 0xFFFFL) return null
                    (a shl 24) or (b shl 16) or c
                }
                4 -> {
                    if (values.any { it > 255L }) return null
                    (values[0] shl 24) or (values[1] shl 16) or (values[2] shl 8) or values[3]
                }
                else -> return null
            }
            val bytes = byteArrayOf(
                ((ipv4Long shr 24) and 0xFF).toByte(),
                ((ipv4Long shr 16) and 0xFF).toByte(),
                ((ipv4Long shr 8) and 0xFF).toByte(),
                (ipv4Long and 0xFF).toByte()
            )
            return try {
                InetAddress.getByAddress(bytes)
            } catch (_: Exception) {
                null
            }
        }

        fun isIpLiteral(host: String): Boolean {
            val bare = host.trim().removePrefix("[").removeSuffix("]")
            return ipv4LiteralRegex.matches(bare) || bare.contains(':') || isNumericOnlyIpv4Like(bare)
        }

        fun isDisallowedInetAddress(
            addr: InetAddress,
            allowPrivateLan: Boolean,
            allowLoopback: Boolean
        ): Boolean {
            if (addr.isAnyLocalAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) {
                return true
            }
            if (addr.isLoopbackAddress && !allowLoopback) {
                return true
            }
            if (addr.isSiteLocalAddress && !allowPrivateLan) {
                return true
            }

            if (addr is Inet4Address) {
                val b = addr.address
                val o0 = b[0].toInt() and 0xFF
                val o1 = b[1].toInt() and 0xFF
                val o2 = b[2].toInt() and 0xFF
                val o3 = b[3].toInt() and 0xFF

                // 0.0.0.0/8 (unspecified / current network)
                if (o0 == 0) return true
                // 127.0.0.0/8 loopback
                if (o0 == 127 && !allowLoopback) return true
                // 169.254.0.0/16 link-local & cloud metadata
                if (o0 == 169 && o1 == 254) return true
                // 100.100.100.200 Alibaba Cloud metadata
                if (o0 == 100 && o1 == 100 && o2 == 100 && o3 == 200) return true
                // 224.0.0.0/4 multicast + 240.0.0.0/4 reserved
                if (o0 >= 224) return true

                if (!allowPrivateLan) {
                    // 10.0.0.0/8
                    if (o0 == 10) return true
                    // 172.16.0.0/12
                    if (o0 == 172 && o1 in 16..31) return true
                    // 192.168.0.0/16
                    if (o0 == 192 && o1 == 168) return true
                    // 100.64.0.0/10 CGNAT
                    if (o0 == 100 && o1 in 64..127) return true
                }
                return false
            }

            if (addr is Inet6Address) {
                val b = addr.address
                val first = b[0].toInt() and 0xFF
                val second = b[1].toInt() and 0xFF

                // :: unspecified or ::1 loopback
                val allZeroPrefix = (0 until 15).all { b[it].toInt() == 0 }
                if (allZeroPrefix && b[15].toInt() == 0) return true
                if (allZeroPrefix && b[15].toInt() == 1) return !allowLoopback

                // fe80::/10 link-local
                if (first == 0xFE && (second and 0xC0) == 0x80) return true
                // ff00::/8 multicast
                if (first == 0xFF) return true
                // fc00::/7 Unique Local IPv6 (private IPv6, includes fd00:ec2::254 AWS metadata)
                if ((first and 0xFE) == 0xFC) return true

                // IPv4-mapped IPv6 (::ffff:0:0/96) or IPv4-compatible IPv6 (::0:0/96)
                val isV4Mapped = (0 until 10).all { b[it].toInt() == 0 } &&
                    (b[10].toInt() and 0xFF) == 0xFF &&
                    (b[11].toInt() and 0xFF) == 0xFF
                val isV4Compat = (0 until 12).all { b[it].toInt() == 0 }
                if (isV4Mapped || isV4Compat) {
                    val v4Bytes = byteArrayOf(b[12], b[13], b[14], b[15])
                    return isDisallowedInetAddress(
                        InetAddress.getByAddress(v4Bytes),
                        allowPrivateLan = allowPrivateLan,
                        allowLoopback = allowLoopback
                    )
                }
            }
            return false
        }

        private fun isHostnameRestricted(
            lowerHost: String,
            allowPrivateLan: Boolean,
            allowLoopback: Boolean
        ): Boolean {
            val bare = lowerHost.removePrefix("[").removeSuffix("]")
            if (bare.isBlank()) return true
            if (bare in disallowedMetadataHosts) return true
            if (bare.endsWith(".internal") || bare.endsWith(".local")) return true
            if (!allowLoopback && (bare == "localhost" || bare.endsWith(".localhost"))) return true
            if (bare.startsWith("169.254.")) return true

            if (isIpLiteral(bare)) {
                val addr = parseNumericIpv4Address(bare) ?: if (!isNumericOnlyIpv4Like(bare)) {
                    try {
                        InetAddress.getByName(bare)
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                } ?: return true
                return isDisallowedInetAddress(
                    addr = addr,
                    allowPrivateLan = allowPrivateLan,
                    allowLoopback = allowLoopback
                )
            }
            return false
        }

        fun normalizeHttpUrl(url: String): String? {
            val trimmed = url.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return null
            if (trimmed.any { it == '\n' || it == '\r' || it == '\t' }) return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            if (parsed.scheme != "http" && parsed.scheme != "https") return null
            val lowerHost = parsed.host.lowercase()
            // Always block metadata, link-local, unspecified, multicast, and private ULA IPv6 across all channels
            if (isHostnameRestricted(lowerHost, allowPrivateLan = true, allowLoopback = true)) {
                return null
            }
            return parsed.newBuilder().fragment(null).build().toString()
        }

        fun normalizeWebResearchUrl(
            url: String,
            allowLoopback: Boolean = isRobolectricRuntime()
        ): String? {
            val baseCanonical = normalizeHttpUrl(url) ?: return null
            val parsed = baseCanonical.toHttpUrlOrNull() ?: return null
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
                return null
            }
            val lowerHost = parsed.host.lowercase()
            if (isHostnameRestricted(lowerHost, allowPrivateLan = false, allowLoopback = allowLoopback)) {
                return null
            }
            return baseCanonical
        }

        fun extractHost(url: String): String {
            return url.trim().toHttpUrlOrNull()?.host
                ?: try {
                    URI(url.trim()).host.orEmpty()
                } catch (_: Exception) {
                    ""
                }
        }

        fun isLoopbackHost(host: String): Boolean {
            val clean = host.trim().lowercase().removePrefix("[").removeSuffix("]")
            if (clean == "localhost" || clean.endsWith(".localhost") || clean == "::1") return true
            if (isIpLiteral(clean)) {
                val addr = parseNumericIpv4Address(clean) ?: if (!isNumericOnlyIpv4Like(clean)) {
                    try {
                        InetAddress.getByName(clean)
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
                return addr?.isLoopbackAddress == true
            }
            return false
        }

        fun isPlaintextNonLoopbackHttp(url: String): Boolean {
            val parsed = url.trim().toHttpUrlOrNull() ?: return false
            return parsed.scheme == "http" && !isLoopbackHost(parsed.host)
        }

        fun isValidHttpUrl(url: String): Boolean {
            return normalizeHttpUrl(url) != null
        }
    }
}
