package com.example.security

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

sealed class AuthorizedHttpResult {
    data class Success(
        val code: Int,
        val message: String,
        val body: String,
        val contentType: String?,
        val durationMs: Long,
        val bytesTransferred: Long,
        val approvalLabel: String
    ) : AuthorizedHttpResult()

    data class HttpFailure(
        val code: Int,
        val message: String,
        val bodyPreview: String,
        val durationMs: Long,
        val bytesTransferred: Long,
        val redirectLocation: String? = null,
        val isOversized: Boolean = false
    ) : AuthorizedHttpResult()

    data class BlockedOrCancelled(
        val reason: String,
        val decisionLabel: String
    ) : AuthorizedHttpResult()

    data class TransportError(
        val reason: String,
        val durationMs: Long
    ) : AuthorizedHttpResult()
}

class SsrfBlockedException(message: String) : IOException(message)

/**
 * Single enforced HTTP execution gateway.
 * Every outbound HTTP/HTTPS call passes through [PermissionGate.requestAuthorization] and
 * atomically consumes its single-use grant via [PermissionGate.consumeGrant] before touching
 * OkHttp. Redirects are disabled and DNS resolution is pinned/validated against SSRF & rebinding.
 */
class AuthorizedHttpClient(
    private val permissionGate: PermissionGate,
    okHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val maxRequestBodyBytes: Int = DEFAULT_MAX_REQUEST_BODY_BYTES,
    private val allowLoopbackTargets: Boolean = PermissionGate.isRobolectricRuntime()
) {
    private val baseDns: Dns = okHttpClient.dns
    private val enforcedNoRedirectClient: OkHttpClient =
        if (!okHttpClient.followRedirects && !okHttpClient.followSslRedirects) {
            okHttpClient
        } else {
            okHttpClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }

    suspend fun execute(
        spec: NetworkRequestSpec,
        requestCustomizer: (Request.Builder) -> Unit = {}
    ): AuthorizedHttpResult = withContext(Dispatchers.IO) {
        if (spec.channel == NetworkChannel.WEB_SEARCH && !spec.httpMethod.equals("GET", ignoreCase = true)) {
            NetworkAuditTracker.recordEvent(
                caller = spec.featureCaller,
                destination = spec.url,
                wasBlocked = true,
                policyReason = "WEB_SEARCH channel permits HTTP GET only",
                internetMode = permissionGate.getInternetMode().name,
                approvalDecision = "BLOCKED_METHOD",
                outcome = "BLOCKED",
                containsSensitiveData = spec.containsSensitiveData
            )
            return@withContext AuthorizedHttpResult.BlockedOrCancelled(
                reason = "Live web research only allows read-only HTTP GET requests.",
                decisionLabel = "BLOCKED_METHOD"
            )
        }

        val authOutcome = permissionGate.requestAuthorization(spec)
        if (authOutcome is NetworkAuthorizationOutcome.Blocked) {
            return@withContext AuthorizedHttpResult.BlockedOrCancelled(
                reason = authOutcome.reason,
                decisionLabel = authOutcome.decisionLabel
            )
        }

        val grant = (authOutcome as NetworkAuthorizationOutcome.Authorized).grant
        val start = permissionGate.clockMillis()
        try {
            val builder = Request.Builder().url(spec.url)
            if (spec.httpMethod.equals("GET", ignoreCase = true)) {
                builder.get()
            }
            requestCustomizer(builder)
            val request = builder.build()

            // Guard against requestCustomizer attaching credentials or body without sensitive confirmation
            val attachedSensitiveHeaders = request.headers.names().any {
                it.lowercase() in SensitiveDataInspector.sensitiveHeaderNames
            }
            if (attachedSensitiveHeaders && !grant.containsSensitiveData) {
                NetworkAuditTracker.recordEvent(
                    caller = spec.featureCaller,
                    destination = spec.url,
                    wasBlocked = true,
                    policyReason = "Blocked sensitive HTTP header not declared for explicit confirmation",
                    internetMode = grant.internetMode.name,
                    approvalDecision = "BLOCKED_UNDECLARED_SENSITIVE_HEADER",
                    outcome = "BLOCKED",
                    containsSensitiveData = true
                )
                return@withContext AuthorizedHttpResult.BlockedOrCancelled(
                    reason = "Request attempted to send sensitive authorization headers without explicit sensitive confirmation.",
                    decisionLabel = "BLOCKED_UNDECLARED_SENSITIVE_HEADER"
                )
            }

            val bodyLength = try {
                request.body?.contentLength() ?: 0L
            } catch (_: Exception) {
                0L
            }
            if (request.body != null && !grant.containsSensitiveData) {
                NetworkAuditTracker.recordEvent(
                    caller = spec.featureCaller,
                    destination = spec.url,
                    wasBlocked = true,
                    policyReason = "Blocked undeclared outbound request body",
                    internetMode = grant.internetMode.name,
                    approvalDecision = "BLOCKED_UNDECLARED_BODY",
                    outcome = "BLOCKED",
                    containsSensitiveData = true
                )
                return@withContext AuthorizedHttpResult.BlockedOrCancelled(
                    reason = "Request attempted to send an outbound payload without explicit confirmation.",
                    decisionLabel = "BLOCKED_UNDECLARED_BODY"
                )
            }
            if (bodyLength > maxRequestBodyBytes) {
                NetworkAuditTracker.recordEvent(
                    caller = spec.featureCaller,
                    destination = spec.url,
                    wasBlocked = true,
                    policyReason = "Rejected oversized outbound request body (${bodyLength}B > ${maxRequestBodyBytes}B)",
                    internetMode = grant.internetMode.name,
                    approvalDecision = "BLOCKED_REQUEST_OVERSIZED",
                    outcome = "BLOCKED",
                    containsSensitiveData = grant.containsSensitiveData
                )
                return@withContext AuthorizedHttpResult.BlockedOrCancelled(
                    reason = "Outbound request payload exceeds ${maxRequestBodyBytes / 1024} KB limit.",
                    decisionLabel = "BLOCKED_REQUEST_OVERSIZED"
                )
            }

            // Consume single-use grant right before socket execution, locking URL/host/caller/method
            permissionGate.consumeGrant(
                grant = grant,
                targetUrl = request.url.toString(),
                targetMethod = request.method,
                expectedCaller = spec.featureCaller
            )

            val ssrfDns = SsrfGuardedDns(
                delegate = baseDns,
                allowPrivateLan = spec.channel != NetworkChannel.WEB_SEARCH,
                allowLoopbackForLiteralHost = allowLoopbackTargets
            )
            val callClient = enforcedNoRedirectClient.newBuilder()
                .dns(ssrfDns)
                .build()

            callClient.newCall(request).execute().use { resp ->
                val elapsed = permissionGate.clockMillis() - start
                if (resp.isRedirect) {
                    val rawLoc = resp.header("Location")?.trim().orEmpty()
                    val resolvedLoc = if (rawLoc.isNotBlank()) {
                        request.url.resolve(rawLoc)?.toString() ?: rawLoc
                    } else null
                    val msg = "Blocked automatic redirect (HTTP ${resp.code}) to preserve per-domain ASK authorization${if (!resolvedLoc.isNullOrBlank()) " -> ${NetworkAuditTracker.sanitizeDestination(resolvedLoc)}" else ""}."
                    NetworkAuditTracker.recordEvent(
                        caller = spec.featureCaller,
                        destination = spec.url,
                        wasBlocked = true,
                        policyReason = msg,
                        internetMode = grant.internetMode.name,
                        approvalDecision = grant.approvalLabel,
                        outcome = "REDIRECT_BLOCKED",
                        durationMs = elapsed,
                        containsSensitiveData = spec.containsSensitiveData
                    )
                    return@withContext AuthorizedHttpResult.HttpFailure(
                        code = resp.code,
                        message = msg,
                        bodyPreview = "",
                        durationMs = elapsed,
                        bytesTransferred = 0L,
                        redirectLocation = resolvedLoc
                    )
                }

                val declaredLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                if (declaredLength > maxResponseBytes) {
                    val msg = "Rejected oversized response (${declaredLength / 1024} KB exceeds ${maxResponseBytes / 1024} KB limit)."
                    NetworkAuditTracker.recordEvent(
                        caller = spec.featureCaller,
                        destination = spec.url,
                        wasBlocked = true,
                        policyReason = msg,
                        internetMode = grant.internetMode.name,
                        approvalDecision = grant.approvalLabel,
                        outcome = "HTTP_OVERSIZED_BLOCKED",
                        durationMs = elapsed,
                        containsSensitiveData = spec.containsSensitiveData
                    )
                    return@withContext AuthorizedHttpResult.HttpFailure(
                        code = 413,
                        message = msg,
                        bodyPreview = "",
                        durationMs = elapsed,
                        bytesTransferred = 0L,
                        isOversized = true
                    )
                }

                val (bytes, exceededLimit) = readBoundedBytes(resp.body, maxResponseBytes)
                if (exceededLimit) {
                    val msg = "Rejected oversized response (stream exceeded ${maxResponseBytes / 1024} KB limit)."
                    NetworkAuditTracker.recordEvent(
                        caller = spec.featureCaller,
                        destination = spec.url,
                        wasBlocked = true,
                        policyReason = msg,
                        internetMode = grant.internetMode.name,
                        approvalDecision = grant.approvalLabel,
                        outcome = "HTTP_OVERSIZED_BLOCKED",
                        durationMs = elapsed,
                        bytesTransferred = bytes.size.toLong(),
                        containsSensitiveData = spec.containsSensitiveData
                    )
                    return@withContext AuthorizedHttpResult.HttpFailure(
                        code = 413,
                        message = msg,
                        bodyPreview = "",
                        durationMs = elapsed,
                        bytesTransferred = bytes.size.toLong(),
                        isOversized = true
                    )
                }

                val bodyText = bytes.toString(Charsets.UTF_8)
                val outcomeLabel = if (resp.isSuccessful) "HTTP_${resp.code}_OK" else "HTTP_${resp.code}_ERR"

                NetworkAuditTracker.recordEvent(
                    caller = spec.featureCaller,
                    destination = spec.url,
                    wasBlocked = false,
                    policyReason = spec.purpose,
                    internetMode = grant.internetMode.name,
                    approvalDecision = grant.approvalLabel,
                    outcome = outcomeLabel,
                    durationMs = elapsed,
                    bytesTransferred = bytes.size.toLong(),
                    containsSensitiveData = spec.containsSensitiveData
                )

                if (resp.isSuccessful) {
                    AuthorizedHttpResult.Success(
                        code = resp.code,
                        message = resp.message,
                        body = bodyText,
                        contentType = resp.header("Content-Type"),
                        durationMs = elapsed,
                        bytesTransferred = bytes.size.toLong(),
                        approvalLabel = grant.approvalLabel
                    )
                } else {
                    AuthorizedHttpResult.HttpFailure(
                        code = resp.code,
                        message = "HTTP ${resp.code} ${resp.message}",
                        bodyPreview = bodyText.take(400),
                        durationMs = elapsed,
                        bytesTransferred = bytes.size.toLong()
                    )
                }
            }
        } catch (se: SecurityException) {
            AuthorizedHttpResult.BlockedOrCancelled(
                reason = se.message ?: "Blocked by network permission gate.",
                decisionLabel = "BLOCKED_SECURITY"
            )
        } catch (ssrf: SsrfBlockedException) {
            val elapsed = permissionGate.clockMillis() - start
            val err = NetworkAuditTracker.sanitizeMessage(ssrf.message ?: "Blocked unsafe resolved destination IP.")
            NetworkAuditTracker.recordEvent(
                caller = spec.featureCaller,
                destination = spec.url,
                wasBlocked = true,
                policyReason = err,
                internetMode = grant.internetMode.name,
                approvalDecision = "BLOCKED_SSRF_DNS",
                outcome = "BLOCKED_SSRF_DNS",
                durationMs = elapsed,
                containsSensitiveData = spec.containsSensitiveData
            )
            AuthorizedHttpResult.BlockedOrCancelled(
                reason = err,
                decisionLabel = "BLOCKED_SSRF_DNS"
            )
        } catch (e: Exception) {
            val elapsed = permissionGate.clockMillis() - start
            val err = NetworkAuditTracker.sanitizeMessage(e.localizedMessage ?: e.javaClass.simpleName)
            NetworkAuditTracker.recordEvent(
                caller = spec.featureCaller,
                destination = spec.url,
                wasBlocked = false,
                policyReason = "Transport error: $err",
                internetMode = grant.internetMode.name,
                approvalDecision = grant.approvalLabel,
                outcome = "TRANSPORT_ERROR",
                durationMs = elapsed,
                containsSensitiveData = spec.containsSensitiveData
            )
            AuthorizedHttpResult.TransportError(reason = err, durationMs = elapsed)
        }
    }

    private class SsrfGuardedDns(
        private val delegate: Dns,
        private val allowPrivateLan: Boolean,
        private val allowLoopbackForLiteralHost: Boolean
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val resolved = delegate.lookup(hostname)
            if (resolved.isEmpty()) {
                throw SsrfBlockedException("No DNS records returned for $hostname.")
            }
            val hostIsExplicitLoopbackLiteral = PermissionGate.isLoopbackHost(hostname)
            val allowLoopbackHere = allowLoopbackForLiteralHost && hostIsExplicitLoopbackLiteral
            for (addr in resolved) {
                if (PermissionGate.isDisallowedInetAddress(addr, allowPrivateLan = allowPrivateLan, allowLoopback = allowLoopbackHere)) {
                    throw SsrfBlockedException(
                        "Blocked resolved IP for $hostname to prevent SSRF or DNS rebinding."
                    )
                }
            }
            return resolved
        }
    }

    private fun readBoundedBytes(body: okhttp3.ResponseBody?, limit: Int): Pair<ByteArray, Boolean> {
        if (body == null) return ByteArray(0) to false
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var exceeded = false
        body.byteStream().use { input ->
            var remaining = limit + 1
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read <= 0) break
                if (out.size() + read > limit) {
                    val allowed = (limit - out.size()).coerceAtLeast(0)
                    if (allowed > 0) out.write(buffer, 0, allowed)
                    exceeded = true
                    break
                }
                out.write(buffer, 0, read)
                remaining -= read
            }
        }
        return out.toByteArray() to exceeded
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 512 * 1024 // 512 KB cap
        const val DEFAULT_MAX_REQUEST_BODY_BYTES = 64 * 1024 // 64 KB cap

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }
}
