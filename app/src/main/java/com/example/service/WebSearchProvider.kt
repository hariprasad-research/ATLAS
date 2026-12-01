package com.example.service

import com.example.security.PermissionGate
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.net.URLEncoder

enum class WebSearchProviderType(
    val id: String,
    val displayName: String,
    val description: String,
    val isGeneralWebSearchEngine: Boolean,
    val isConfigured: Boolean
) {
    WIKIPEDIA_PUBLIC_API(
        id = "wikipedia_public_api",
        displayName = "Wikipedia Public API",
        description = "Free public Wikimedia query API (en.wikipedia.org). Encyclopedia lookup only — not a general web search engine.",
        isGeneralWebSearchEngine = false,
        isConfigured = true
    ),
    DIRECT_URL_ONLY(
        id = "direct_url_only",
        displayName = "Direct URL Only",
        description = "No search provider configured. Retrieves only explicit http(s):// URLs you supply.",
        isGeneralWebSearchEngine = false,
        isConfigured = false
    )
}

data class RetrievedWebSource(
    val url: String,
    val title: String,
    val excerpt: String,
    val retrievedAt: Long,
    val status: String, // "RETRIEVED", "DENIED", "CANCELLED", "REDIRECT_BLOCKED", "HTTP_ERROR", "UNSUPPORTED_CONTENT_TYPE", "OVERSIZED", "MALFORMED_URL", "NO_SEARCH_PROVIDER", etc.
    val errorDetail: String? = null,
    val isFromRedirect: Boolean = false,
    val contentType: String? = null
)

data class ResearchProgressState(
    val isRunning: Boolean = false,
    val stageLabel: String = "Idle",
    val isAwaitingApproval: Boolean = false,
    val sourceCount: Int = 0,
    val sources: List<RetrievedWebSource> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val usedLiveWeb: Boolean = false,
    val lastCompletedAt: Long? = null
)

data class ResearchAssessment(
    val shouldAttemptWebRetrieval: Boolean,
    val reason: String,
    val explicitUrls: List<String>,
    val rejectedUrlTokens: List<String>,
    val requiresCurrentOrExternalInfo: Boolean
)

data class WebSearchCandidate(
    val title: String,
    val url: String,
    val excerpt: String
)

interface WebSearchProvider {
    val providerId: String
    val displayName: String
    val isConfigured: Boolean
    val isGeneralWebSearchEngine: Boolean
    fun buildSearchUrl(query: String): String?
    fun parseResponse(requestedUrl: String, rawBody: String, contentType: String?): List<WebSearchCandidate>
}

class WikipediaWebSearchProvider : WebSearchProvider {
    override val providerId: String = WebSearchProviderType.WIKIPEDIA_PUBLIC_API.id
    override val displayName: String = WebSearchProviderType.WIKIPEDIA_PUBLIC_API.displayName
    override val isConfigured: Boolean = true
    override val isGeneralWebSearchEngine: Boolean = false

    override fun buildSearchUrl(query: String): String? {
        val clean = query.trim()
        if (clean.isBlank()) return null
        return "https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&utf8=1&srlimit=3&srsearch=" +
            URLEncoder.encode(clean, "UTF-8")
    }

    override fun parseResponse(
        requestedUrl: String,
        rawBody: String,
        contentType: String?
    ): List<WebSearchCandidate> = WebContentSanitizer.parseWebCandidates(
        requestedUrl = requestedUrl,
        rawBody = rawBody,
        contentType = contentType,
        isSearchEndpoint = true
    )
}

class UnconfiguredWebSearchProvider : WebSearchProvider {
    override val providerId: String = WebSearchProviderType.DIRECT_URL_ONLY.id
    override val displayName: String = WebSearchProviderType.DIRECT_URL_ONLY.displayName
    override val isConfigured: Boolean = false
    override val isGeneralWebSearchEngine: Boolean = false

    override fun buildSearchUrl(query: String): String? = null

    override fun parseResponse(
        requestedUrl: String,
        rawBody: String,
        contentType: String?
    ): List<WebSearchCandidate> = emptyList()
}

class CustomEndpointWebSearchProvider(
    private val urlBuilder: (String) -> String,
    override val displayName: String = "Configured Web Research Endpoint"
) : WebSearchProvider {
    override val providerId: String = "custom_endpoint"
    override val isConfigured: Boolean = true
    override val isGeneralWebSearchEngine: Boolean = false

    override fun buildSearchUrl(query: String): String? {
        val clean = query.trim().take(256)
        if (clean.isBlank()) return null
        return urlBuilder(clean).takeIf { it.isNotBlank() }
    }

    override fun parseResponse(
        requestedUrl: String,
        rawBody: String,
        contentType: String?
    ): List<WebSearchCandidate> = WebContentSanitizer.parseWebCandidates(
        requestedUrl = requestedUrl,
        rawBody = rawBody,
        contentType = contentType,
        isSearchEndpoint = true
    )
}

object WebContentSanitizer {
    private val anySchemeUrlTokenRegex = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://[^\s<>"'\)]*""")
    private val scriptOrStyleRegex = Regex("""(?is)<(script|style|noscript|iframe|object|embed|svg)\b[^>]*>.*?</\1>""")
    private val selfClosingEmbedRegex = Regex("""(?is)<(iframe|object|embed|script|link|meta)\b[^>]*/>""")
    private val htmlCommentRegex = Regex("""(?s)<!--.*?-->""")
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val multiSpaceRegex = Regex("""\s+""")
    private val promptBoundaryTokenRegex = Regex(
        """(?i)(<\|[^|>\r\n]{1,32}\|>|<<\/?SYS>>|\[\/?INST\]|\[(?:\/|END\s+|BEGIN\s+)?(?:SYSTEM|UNTRUSTED)[^\]]*\]|<\/?s>)"""
    )

    private val allowedMediaTypes = setOf(
        "text/html",
        "text/plain",
        "application/json",
        "application/xhtml+xml",
        "text/markdown",
        "text/x-markdown",
        "application/xml",
        "text/xml"
    )

    data class UrlExtractionResult(
        val validCanonicalUrls: List<String>,
        val invalidUrlTokens: List<String>
    )

    fun extractAndValidateUrls(
        text: String,
        maxUrls: Int = 3,
        allowLoopback: Boolean = PermissionGate.isRobolectricRuntime()
    ): UrlExtractionResult {
        val valid = linkedSetOf<String>()
        val invalid = mutableListOf<String>()
        for (match in anySchemeUrlTokenRegex.findAll(text)) {
            val rawToken = match.value.trimEnd('.', ',', ';', ')', ']')
            val canonical = PermissionGate.normalizeWebResearchUrl(rawToken, allowLoopback = allowLoopback)
            if (canonical != null) {
                if (valid.size < maxUrls) {
                    valid.add(canonical)
                }
            } else {
                invalid.add(rawToken)
            }
        }
        return UrlExtractionResult(
            validCanonicalUrls = valid.toList(),
            invalidUrlTokens = invalid.distinct()
        )
    }

    fun isSupportedContentType(contentType: String?, bodyPreview: String = ""): Boolean {
        if (contentType.isNullOrBlank()) {
            val sample = bodyPreview.take(256)
            val nonPrintable = sample.count { ch ->
                ch != '\n' && ch != '\r' && ch != '\t' && ch.isISOControl()
            }
            return nonPrintable == 0
        }
        val mediaType = contentType.substringBefore(';').trim().lowercase()
        if (mediaType in allowedMediaTypes) return true
        if (mediaType.startsWith("text/")) return true
        if (mediaType.endsWith("+json") || mediaType.endsWith("+xml")) return true
        return false
    }

    fun stripPromptInjectionTokens(raw: String): String {
        val decodedEscapes = raw
            .replace("\\u003c", "<", ignoreCase = true)
            .replace("\\u003e", ">", ignoreCase = true)
            .replace("\\u007c", "|", ignoreCase = true)
        return promptBoundaryTokenRegex.replace(decodedEscapes, " [filtered-marker] ")
    }

    fun stripHtmlAndSanitize(raw: String, maxChars: Int = 1200): String {
        val noScripts = scriptOrStyleRegex.replace(raw, " ")
        val noSelfClosing = selfClosingEmbedRegex.replace(noScripts, " ")
        val noComments = htmlCommentRegex.replace(noSelfClosing, " ")
        val noTags = htmlTagRegex.replace(noComments, " ")
        val decoded = noTags
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        // Strip any tags revealed by HTML-entity decoding (e.g., &lt;script&gt;)
        val noDecodedTags = scriptOrStyleRegex.replace(decoded, " ")
            .let { htmlTagRegex.replace(it, " ") }
        val noControl = noDecodedTags.filter { ch ->
            ch == '\n' || ch == '\t' || (!ch.isISOControl())
        }
        val cleanMarkers = stripPromptInjectionTokens(noControl)
        return multiSpaceRegex.replace(cleanMarkers, " ").trim().take(maxChars)
    }

    fun parseWebCandidates(
        requestedUrl: String,
        rawBody: String,
        contentType: String?,
        isSearchEndpoint: Boolean = false
    ): List<WebSearchCandidate> {
        val trimmed = rawBody.trim()
        if (trimmed.isBlank()) return emptyList()
        if (!isSupportedContentType(contentType, trimmed)) return emptyList()

        val canonicalRequested = PermissionGate.normalizeHttpUrl(requestedUrl) ?: requestedUrl
        val requestedHost = PermissionGate.extractHost(canonicalRequested)

        // 1. JSON Search API Formats ONLY when parsing an authorized search provider endpoint
        if (isSearchEndpoint && trimmed.startsWith("{")) {
            try {
                val json = JSONObject(trimmed)
                val queryObj = json.optJSONObject("query")
                val searchArray = queryObj?.optJSONArray("search")
                if (searchArray != null && searchArray.length() > 0) {
                    val results = mutableListOf<WebSearchCandidate>()
                    val seenUrls = hashSetOf<String>()
                    for (i in 0 until minOf(3, searchArray.length())) {
                        val item = searchArray.getJSONObject(i)
                        val title = stripHtmlAndSanitize(item.optString("title", "Web Result"), 120)
                        val pageId = item.optLong("pageid", 0L)
                        val excerpt = stripHtmlAndSanitize(item.optString("snippet", ""), 450)
                        val itemUrlRaw = item.optString("url", "")
                        val normalizedItemUrl = if (itemUrlRaw.isNotBlank()) {
                            PermissionGate.normalizeWebResearchUrl(itemUrlRaw)
                        } else null
                        // Prevent cross-domain citation spoofing inside search JSON payloads
                        val candidateUrl = when {
                            normalizedItemUrl != null &&
                                PermissionGate.extractHost(normalizedItemUrl).equals(requestedHost, ignoreCase = true) -> normalizedItemUrl
                            pageId > 0L && requestedHost.equals("en.wikipedia.org", ignoreCase = true) ->
                                "https://en.wikipedia.org/?curid=$pageId"
                            pageId > 0L && PermissionGate.isLoopbackHost(requestedHost) ->
                                "https://en.wikipedia.org/?curid=$pageId"
                            else -> canonicalRequested
                        }
                        if ((title.isNotBlank() || excerpt.isNotBlank()) && seenUrls.add(candidateUrl)) {
                            results.add(
                                WebSearchCandidate(
                                    title = title.ifBlank { "Search Match" },
                                    url = candidateUrl,
                                    excerpt = excerpt.ifBlank { title }
                                )
                            )
                        }
                    }
                    if (results.isNotEmpty()) return results
                }
            } catch (_: Exception) {
                return emptyList()
            }
        }

        // 2. Direct HTML, Plaintext, or JSON Document: ALWAYS cite the exact fetched URL only
        val isJson = contentType?.contains("json", ignoreCase = true) == true || trimmed.startsWith("{") || trimmed.startsWith("[")
        val titleMatch = Regex("""(?is)<title[^>]*>(.*?)</title>""").find(trimmed)?.groupValues?.getOrNull(1)
        val cleanTitle = titleMatch?.let { stripHtmlAndSanitize(it, 120) }?.takeIf { it.isNotBlank() }
            ?: "External Web Document ($requestedHost)"
        val cleanExcerpt = if (isJson) {
            stripPromptInjectionTokens(multiSpaceRegex.replace(trimmed, " ").trim()).take(1200)
        } else {
            stripHtmlAndSanitize(trimmed, 1200)
        }
        if (cleanExcerpt.isBlank()) return emptyList()

        return listOf(
            WebSearchCandidate(
                title = cleanTitle,
                url = canonicalRequested,
                excerpt = cleanExcerpt
            )
        )
    }

    fun resolveRedirectTarget(
        currentUrl: String,
        locationHeader: String,
        allowLoopback: Boolean = PermissionGate.isRobolectricRuntime()
    ): String? {
        val base = currentUrl.toHttpUrlOrNull() ?: return null
        val resolved = base.resolve(locationHeader.trim()) ?: return null
        // Never permit a non-loopback endpoint to redirect into loopback
        if (!PermissionGate.isLoopbackHost(base.host) && PermissionGate.isLoopbackHost(resolved.host)) {
            return null
        }
        return PermissionGate.normalizeWebResearchUrl(resolved.toString(), allowLoopback = allowLoopback)
    }
}
