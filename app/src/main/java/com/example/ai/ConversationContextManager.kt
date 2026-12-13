package com.example.ai

import com.example.service.WebContentSanitizer
import kotlin.math.ceil

data class PreparedChatPrompt(
    val prompt: String,
    val includedMessages: List<ChatMessage>,
    val droppedMessageCount: Int,
    val includedSummary: String?,
    val estimatedPromptTokens: Int,
    val promptTokenBudget: Int
)

/**
 * Token-aware ChatML conversation window manager for ATLAS local inference.
 * Guarantees:
 * - Preserves chronological system / user / assistant roles.
 * - Never silently discards the latest user message.
 * - Keeps as many recent turns as fit within [contextSize] minus [maxResponseTokens].
 * - Summarizes overflowed older turns deterministically from actual DB records without fabrication.
 */
object ConversationContextManager {

    private const val FRAMING_TOKENS_PER_TURN = 12
    private const val ASSISTANT_PRIMER_TOKENS = 8
    private const val SAFETY_HEADROOM_TOKENS = 48
    private const val SUMMARY_RESERVE_TOKENS = 160

    private val UI_FOOTER_PATTERNS = listOf(
        Regex("\\n*\\*\\(Generation stopped by owner\\.\\)\\*\\s*$"),
        Regex("\\n*\\*\\(Generation stopped before any output was produced\\.\\)\\*\\s*$"),
        Regex("\\n*\\*\\(Compiled on-device from approved external web sources[^)]*\\)\\*\\s*$"),
        Regex("\\n*\\*\\(Degraded Mode:[^)]*\\)\\*\\s*$")
    )

    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var asciiAlnum = 0
        var asciiOther = 0
        var nonAscii = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            when {
                cp < 128 -> {
                    if (cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code || cp in '0'.code..'9'.code || cp == ' '.code) {
                        asciiAlnum++
                    } else {
                        asciiOther++
                    }
                }
                else -> nonAscii++
            }
            i += charCount
        }
        val estimated = (asciiAlnum / 3.5) + (asciiOther / 1.8) + (nonAscii * 1.35)
        return ceil(estimated).toInt().coerceAtLeast(1)
    }

    fun truncateToTokenBudget(text: String, maxTokens: Int): String {
        if (maxTokens <= 0 || text.isEmpty()) return ""
        if (estimateTokens(text) <= maxTokens) return text

        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            val candidate = text.substring(0, mid)
            if (estimateTokens(candidate) <= maxTokens) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        if (low <= 0) return ""
        var cut = text.substring(0, low)
        val lastSpace = cut.lastIndexOfAny(charArrayOf(' ', '\n'))
        if (lastSpace > (low * 0.7).toInt()) {
            cut = cut.substring(0, lastSpace)
        }
        return cut.trimEnd()
    }

    fun sanitizeTurnContent(raw: String): String {
        var cleaned = WebContentSanitizer.stripPromptInjectionTokens(raw).trim()
        for (pattern in UI_FOOTER_PATTERNS) {
            cleaned = pattern.replace(cleaned, "").trim()
        }
        return cleaned
    }

    fun normalizeRole(rawRole: String): String {
        return when (rawRole.trim().lowercase()) {
            "user", "assistant", "system" -> rawRole.trim().lowercase()
            "tool" -> "assistant"
            else -> "user"
        }
    }

    fun prepareChatMlPrompt(
        systemDirective: String,
        messages: List<ChatMessage>,
        contextSize: Int = 2048,
        maxResponseTokens: Int = 256
    ): PreparedChatPrompt {
        val safeCtx = contextSize.coerceIn(512, 4096)
        val safeResp = maxResponseTokens.coerceIn(32, (safeCtx / 2).coerceAtLeast(64))
        val promptTokenBudget = (safeCtx - safeResp - SAFETY_HEADROOM_TOKENS).coerceAtLeast(256)
        val packingBudget = (promptTokenBudget - ASSISTANT_PRIMER_TOKENS).coerceAtLeast(240)

        val cleanedMessages = messages.mapNotNull { msg ->
            val role = normalizeRole(msg.role)
            val content = sanitizeTurnContent(msg.content)
            if (content.isBlank()) null else ChatMessage(role = role, content = content)
        }

        // Priority 1: Reserve the latest user turn AND any trailing messages so recent input is NEVER silently discarded.
        val latestUserIndex = cleanedMessages.indexOfLast { it.role == "user" }
            .let { idx -> if (idx >= 0) idx else cleanedMessages.lastIndex }

        val tailSlice = if (latestUserIndex >= 0) {
            cleanedMessages.subList(latestUserIndex, cleanedMessages.size)
        } else {
            emptyList()
        }
        val maxTailTotalTokens = (packingBudget * 0.60).toInt().coerceAtLeast(128)
        val boundedTailMessages = mutableListOf<ChatMessage>()
        var tailTokens = 0
        if (tailSlice.isNotEmpty()) {
            val primaryLatest = tailSlice.first()
            val primaryLimit = if (tailSlice.size == 1) maxTailTotalTokens else (maxTailTotalTokens * 0.75).toInt().coerceAtLeast(96)
            val primaryContent = if (estimateTokens(primaryLatest.content) > primaryLimit) {
                truncateToTokenBudget(primaryLatest.content, primaryLimit)
            } else {
                primaryLatest.content
            }
            boundedTailMessages.add(primaryLatest.copy(content = primaryContent))
            tailTokens += estimateTokens(primaryContent) + FRAMING_TOKENS_PER_TURN

            for (extra in tailSlice.drop(1)) {
                val remTail = (maxTailTotalTokens - tailTokens - FRAMING_TOKENS_PER_TURN).coerceAtLeast(0)
                if (remTail < 24) break
                val extraContent = if (estimateTokens(extra.content) > remTail) {
                    truncateToTokenBudget(extra.content, remTail)
                } else {
                    extra.content
                }
                if (extraContent.isNotBlank()) {
                    boundedTailMessages.add(extra.copy(content = extraContent))
                    tailTokens += estimateTokens(extraContent) + FRAMING_TOKENS_PER_TURN
                }
            }
        }

        // Priority 2: Bound the system directive so recent conversation history always keeps breathing room.
        val remainingAfterTail = (packingBudget - tailTokens - FRAMING_TOKENS_PER_TURN).coerceAtLeast(96)
        val maxSystemTokens = (packingBudget * 0.36).toInt().coerceIn(96, remainingAfterTail)
        val baseSystem = WebContentSanitizer.stripPromptInjectionTokens(systemDirective).trim()
        val boundedBaseSystem = truncateToTokenBudget(baseSystem, maxSystemTokens)
        val systemTokens = estimateTokens(boundedBaseSystem) + FRAMING_TOKENS_PER_TURN

        // Priority 3: Walk backward from the message right before latestUserIndex to pack recent turns.
        val historyBudgetBeforeSummary = (packingBudget - tailTokens - systemTokens).coerceAtLeast(0)
        val priorMessages = if (latestUserIndex > 0) {
            cleanedMessages.subList(0, latestUserIndex)
        } else {
            emptyList()
        }

        val maxSingleHistoryTurnTokens = (packingBudget * 0.25).toInt().coerceIn(96, 360)
        val selectedReversed = mutableListOf<ChatMessage>()
        var usedHistoryTokens = 0
        var firstIncludedIdx = priorMessages.size

        // Reserve space upfront for an extractive summary if there are many prior messages.
        val mightNeedSummary = priorMessages.size > 4
        val summaryReserve = if (mightNeedSummary && historyBudgetBeforeSummary > SUMMARY_RESERVE_TOKENS + 96) {
            SUMMARY_RESERVE_TOKENS
        } else {
            0
        }
        val recentTurnBudget = (historyBudgetBeforeSummary - summaryReserve).coerceAtLeast(0)

        for (idx in priorMessages.indices.reversed()) {
            val candidate = priorMessages[idx]
            val candidateContent = if (estimateTokens(candidate.content) > maxSingleHistoryTurnTokens) {
                truncateToTokenBudget(candidate.content, maxSingleHistoryTurnTokens)
            } else {
                candidate.content
            }
            val turnTokens = estimateTokens(candidateContent) + FRAMING_TOKENS_PER_TURN
            if (usedHistoryTokens + turnTokens <= recentTurnBudget) {
                selectedReversed.add(candidate.copy(content = candidateContent))
                usedHistoryTokens += turnTokens
                firstIncludedIdx = idx
            } else {
                break
            }
        }

        // Enforce both token budget and character density guard (safe for 2048-token llama.cpp windows)
        val maxPromptChars = (safeCtx * 2.65).toInt().coerceAtLeast(1024)
        while (selectedReversed.isNotEmpty()) {
            val projectedChars = boundedBaseSystem.length + 64 +
                boundedTailMessages.sumOf { it.content.length + 28 } +
                selectedReversed.sumOf { it.content.length + 28 } +
                (if (firstIncludedIdx > 0) 320 else 0)
            if (projectedChars <= maxPromptChars) break
            val removed = selectedReversed.removeAt(selectedReversed.lastIndex)
            usedHistoryTokens = (usedHistoryTokens - (estimateTokens(removed.content) + FRAMING_TOKENS_PER_TURN))
                .coerceAtLeast(0)
            firstIncludedIdx++
        }

        val droppedMessages = if (firstIncludedIdx > 0) {
            priorMessages.subList(0, firstIncludedIdx)
        } else {
            emptyList()
        }

        // Priority 4: Build deterministic factual summary if older turns were truncated.
        val remainingForSummary = (packingBudget - tailTokens - systemTokens - usedHistoryTokens - FRAMING_TOKENS_PER_TURN).coerceAtLeast(0)
        val summaryText = if (droppedMessages.isNotEmpty() && remainingForSummary >= 40) {
            buildExtractiveSummary(
                droppedMessages = droppedMessages,
                maxTokens = remainingForSummary.coerceAtMost(SUMMARY_RESERVE_TOKENS)
            )
        } else {
            null
        }

        val finalOrderedMessages = buildList {
            addAll(selectedReversed.asReversed())
            addAll(boundedTailMessages)
        }

        val prompt = buildString {
            append("<|im_start|>system\n")
            append(boundedBaseSystem)
            append("<|im_end|>\n")
            if (!summaryText.isNullOrBlank()) {
                append("<|im_start|>system\n")
                append(summaryText)
                append("<|im_end|>\n")
            }
            for (msg in finalOrderedMessages) {
                append("<|im_start|>")
                append(msg.role)
                append('\n')
                append(msg.content)
                append("<|im_end|>\n")
            }
            append("<|im_start|>assistant\n")
        }

        return PreparedChatPrompt(
            prompt = prompt,
            includedMessages = finalOrderedMessages,
            droppedMessageCount = droppedMessages.size,
            includedSummary = summaryText,
            estimatedPromptTokens = estimateTokens(prompt),
            promptTokenBudget = promptTokenBudget
        )
    }

    internal fun buildExtractiveSummary(
        droppedMessages: List<ChatMessage>,
        maxTokens: Int
    ): String {
        if (droppedMessages.isEmpty() || maxTokens < 32) return ""
        val header = "EARLIER CONVERSATION SUMMARY (${droppedMessages.size} earlier messages in this session; factual recap only):"
        val lines = mutableListOf<String>()
        var usedTokens = estimateTokens(header) + 2

        // Prioritize user turns (topics, stated facts, corrections) plus compact assistant answers
        val condensedPoints = droppedMessages.mapNotNull { msg ->
            val singleLine = msg.content.replace(Regex("\\s+"), " ").trim()
            if (singleLine.isBlank()) return@mapNotNull null
            val prefix = when (msg.role) {
                "user" -> "User"
                "assistant" -> "ATLAS"
                else -> "Note"
            }
            val limit = if (msg.role == "user") 90 else 75
            val excerpt = if (singleLine.length > limit) singleLine.take(limit).trimEnd() + "..." else singleLine
            "- $prefix: $excerpt"
        }

        // Keep earliest anchor turns + most recent overflow turns if there are many
        val selectedPoints = if (condensedPoints.size <= 6) {
            condensedPoints
        } else {
            condensedPoints.take(2) + condensedPoints.takeLast(4)
        }

        for (point in selectedPoints) {
            val t = estimateTokens(point) + 1
            if (usedTokens + t <= maxTokens) {
                lines.add(point)
                usedTokens += t
            } else {
                break
            }
        }

        if (lines.isEmpty()) return ""
        return buildString {
            append(header)
            for (line in lines) {
                append('\n').append(line)
            }
        }
    }
}
