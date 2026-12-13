package com.example.ai

import android.content.Context
import com.example.ai.providers.LocalInferenceProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ToolExecutionLogEntity
import com.example.security.KeystoreManager
import com.example.security.PermissionGate
import com.example.ui.InteractionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Unified self-contained ATLAS CORE AI orchestrator.
 * Routes all SEARCH, CONNECTION, and FULL ACCESS turns exclusively through
 * on-device memory, knowledge retrieval, and the local GGUF engine.
 */
class MouseEngine(
    private val context: Context,
    val database: AppDatabase,
    val permissionGate: PermissionGate,
    val keystoreManager: KeystoreManager
) {
    val localProvider = LocalInferenceProvider(
        context,
        database.memoryDao(),
        database.knowledgeDao(),
        database.researchDao()
    )

    fun cancelActiveGeneration() {
        localProvider.runtime.requestCancelGeneration()
    }

    /**
     * Executes the unified local intelligence pipeline across SEARCH, CONNECTION, and FULL_ACCESS modes,
     * emitting streaming tokens while writing final validated responses to the unified Room database.
     */
    fun processUserMessageStreaming(
        conversationId: String,
        userText: String,
        interactionMode: InteractionMode = InteractionMode.SEARCH,
        externalResearchContext: String = "",
        externalSources: List<String> = emptyList(),
        usedLiveWeb: Boolean = false,
        maxTokens: Int = 256,
        temperature: Float = 0.7f,
        contextSize: Int = com.example.ai.runtime.LocalGgufRuntime.DEFAULT_CONTEXT_SIZE
    ): Flow<StreamingGenerationEvent> = flow {
        val trimmed = userText.trim()
        if (trimmed.isBlank()) {
            emit(
                StreamingGenerationEvent.Completed(
                    GenerationResult(
                        content = "Please enter a non-empty message or question for ATLAS.",
                        providerName = localProvider.name,
                        isOnline = false,
                        isGenuineNeuralInference = false,
                        sourcesUsed = listOf("Input Validation"),
                        confidence = 1.0f,
                        error = "EMPTY_PROMPT"
                    )
                )
            )
            return@flow
        }
        val now = System.currentTimeMillis()

        // 1. Record clean User Message on the single active conversation (never polluted by raw web blocks)
        val userMessage = MessageEntity(
            conversationId = conversationId,
            role = "user",
            content = trimmed,
            timestamp = now,
            operatingMode = interactionMode.name
        )
        database.messageDao().insertMessage(userMessage)
        updateConversationMeta(conversationId, interactionMode, firstUserPrompt = trimmed)

        if (permissionGate.isEmergencyStopped()) {
            val blockedReply = "ATLAS Emergency Stop is currently engaged. All AI execution, tool access, and external requests are halted until released by the owner in Core Governance."
            val blockedMsg = MessageEntity(
                conversationId = conversationId,
                role = "assistant",
                content = blockedReply,
                providerUsed = "ATLAS Emergency Stop Guard",
                isOnline = false,
                timestamp = System.currentTimeMillis(),
                sourcesJson = "[\"Hard Core Emergency Stop\"]",
                confidence = 1.0f,
                operatingMode = interactionMode.name
            )
            database.messageDao().insertMessage(blockedMsg)
            updateConversationMeta(conversationId, interactionMode)
            emit(
                StreamingGenerationEvent.Completed(
                    GenerationResult(
                        content = blockedReply,
                        providerName = "ATLAS Emergency Stop Guard",
                        isOnline = false,
                        isGenuineNeuralInference = false,
                        sourcesUsed = listOf("Hard Core Emergency Stop"),
                        confidence = 1.0f,
                        wasCancelled = true
                    )
                )
            )
            return@flow
        }

        // 2. Direct Memory Commands ("Remember that ..." / "Forget ...")
        val directMemoryReply = handleDirectMemoryCommand(conversationId, trimmed, interactionMode)
        if (directMemoryReply != null) {
            emit(
                StreamingGenerationEvent.Completed(
                    GenerationResult(
                        content = directMemoryReply.content,
                        providerName = directMemoryReply.providerUsed,
                        isOnline = false,
                        isGenuineNeuralInference = false,
                        sourcesUsed = listOf("Personal Memory Vault"),
                        confidence = 1.0f
                    )
                )
            )
            return@flow
        }

        // 3. Gather Unified Mode Context + Full Persisted Conversation History
        val (baseContextInfo, enabledConnId, connCount, devCount) = buildUnifiedModeContext(trimmed, interactionMode)
        val safeExternalContext = if (externalResearchContext.isNotBlank()) {
            com.example.service.WebContentSanitizer.stripPromptInjectionTokens(externalResearchContext)
        } else {
            ""
        }
        val contextInfo = if (safeExternalContext.isNotBlank()) {
            "$baseContextInfo\n$safeExternalContext"
        } else {
            baseContextInfo
        }
        val conversationHistory = database.messageDao().getMessagesList(conversationId).map {
            ChatMessage(role = it.role, content = it.content)
        }

        val genRequest = GenerationRequest(
            messages = conversationHistory,
            contextInfo = contextInfo,
            temperature = temperature.coerceIn(0.0f, 1.5f),
            maxTokens = maxTokens.coerceIn(32, 1024),
            contextSize = contextSize.coerceIn(
                com.example.ai.runtime.LocalGgufRuntime.MIN_CONTEXT_SIZE,
                com.example.ai.runtime.LocalGgufRuntime.MAX_CONTEXT_SIZE
            ),
            interactionMode = interactionMode.name
        )

        var finalResult: GenerationResult? = null
        var accumulatedStreamText = ""
        var savedAssistantMessage = false

        try {
            localProvider.generateStreaming(genRequest).collect { event ->
                when (event) {
                    is StreamingGenerationEvent.Token -> {
                        accumulatedStreamText = event.accumulatedText
                        emit(event)
                    }
                    is StreamingGenerationEvent.Completed -> {
                        finalResult = event.result
                    }
                }
            }

            val genResult = finalResult ?: localProvider.generate(genRequest)

            if (interactionMode != InteractionMode.SEARCH) {
                logModeExecution(interactionMode, enabledConnId, trimmed, genResult.providerName, connCount, devCount)
            }

            val finalContent = if (usedLiveWeb && !genResult.isGenuineNeuralInference && safeExternalContext.isNotBlank()) {
                "${safeExternalContext.trim()}\n\n*(Compiled on-device from approved external web sources — Degraded Mode: Neural GGUF synthesis unavailable.)*"
            } else {
                genResult.content
            }
            val mergedSources = (externalSources + genResult.sourcesUsed).distinct()
            val providerLabel = if (usedLiveWeb) "${genResult.providerName} + Live Web" else genResult.providerName

            val assistantMessage = MessageEntity(
                conversationId = conversationId,
                role = "assistant",
                content = finalContent,
                providerUsed = providerLabel,
                isOnline = false, // AI reasoning always remains local-only
                timestamp = System.currentTimeMillis(),
                sourcesJson = org.json.JSONArray(mergedSources).toString(),
                confidence = genResult.confidence,
                operatingMode = interactionMode.name
            )
            database.messageDao().insertMessage(assistantMessage)
            savedAssistantMessage = true
            updateConversationMeta(conversationId, interactionMode)

            emit(
                StreamingGenerationEvent.Completed(
                    genResult.copy(
                        content = finalContent,
                        providerName = providerLabel,
                        isOnline = false,
                        sourcesUsed = mergedSources
                    )
                )
            )
        } catch (ce: kotlinx.coroutines.CancellationException) {
            if (!savedAssistantMessage) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    val partial = finalResult?.content?.trim()?.takeIf { it.isNotBlank() }
                        ?: accumulatedStreamText.trim().let { raw ->
                            if (raw.isNotBlank()) "$raw\n\n*(Generation stopped by owner.)*"
                            else "Generation stopped by owner."
                        }
                    val mergedSources = (externalSources + (finalResult?.sourcesUsed ?: listOf("Cancelled Generation"))).distinct()
                    val assistantMessage = MessageEntity(
                        conversationId = conversationId,
                        role = "assistant",
                        content = partial,
                        providerUsed = finalResult?.providerName ?: localProvider.name,
                        isOnline = false,
                        timestamp = System.currentTimeMillis(),
                        sourcesJson = org.json.JSONArray(mergedSources).toString(),
                        confidence = 1.0f,
                        operatingMode = interactionMode.name
                    )
                    database.messageDao().insertMessage(assistantMessage)
                    savedAssistantMessage = true
                    updateConversationMeta(conversationId, interactionMode)
                }
            }
            throw ce
        }
    }.flowOn(Dispatchers.IO)

    suspend fun processUserMessage(
        conversationId: String,
        userText: String,
        interactionMode: InteractionMode = InteractionMode.SEARCH,
        maxTokens: Int = 256,
        temperature: Float = 0.7f,
        contextSize: Int = com.example.ai.runtime.LocalGgufRuntime.DEFAULT_CONTEXT_SIZE
    ): MessageEntity = withContext(Dispatchers.IO) {
        val trimmed = userText.trim()
        if (trimmed.isBlank()) {
            return@withContext MessageEntity(
                conversationId = conversationId,
                role = "assistant",
                content = "Please enter a non-empty message or question for ATLAS.",
                providerUsed = localProvider.name,
                isOnline = false,
                timestamp = System.currentTimeMillis(),
                sourcesJson = "[\"Input Validation\"]",
                confidence = 1.0f,
                operatingMode = interactionMode.name
            )
        }
        val now = System.currentTimeMillis()

        val userMessage = MessageEntity(
            conversationId = conversationId,
            role = "user",
            content = trimmed,
            timestamp = now,
            operatingMode = interactionMode.name
        )
        database.messageDao().insertMessage(userMessage)
        updateConversationMeta(conversationId, interactionMode, firstUserPrompt = trimmed)

        if (permissionGate.isEmergencyStopped()) {
            val blockedReply = "ATLAS Emergency Stop is currently engaged. All AI execution, tool access, and external requests are halted until released by the owner in Core Governance."
            val blockedMsg = MessageEntity(
                conversationId = conversationId,
                role = "assistant",
                content = blockedReply,
                providerUsed = "ATLAS Emergency Stop Guard",
                isOnline = false,
                timestamp = System.currentTimeMillis(),
                sourcesJson = "[\"Hard Core Emergency Stop\"]",
                confidence = 1.0f,
                operatingMode = interactionMode.name
            )
            database.messageDao().insertMessage(blockedMsg)
            updateConversationMeta(conversationId, interactionMode)
            return@withContext blockedMsg
        }

        handleDirectMemoryCommand(conversationId, trimmed, interactionMode)?.let { return@withContext it }

        val (contextInfo, enabledConnId, connCount, devCount) = buildUnifiedModeContext(trimmed, interactionMode)
        val conversationHistory = database.messageDao().getMessagesList(conversationId).map {
            ChatMessage(role = it.role, content = it.content)
        }

        val genResult = localProvider.generate(
            GenerationRequest(
                messages = conversationHistory,
                contextInfo = contextInfo,
                temperature = temperature.coerceIn(0.0f, 1.5f),
                maxTokens = maxTokens.coerceIn(32, 1024),
                contextSize = contextSize.coerceIn(
                    com.example.ai.runtime.LocalGgufRuntime.MIN_CONTEXT_SIZE,
                    com.example.ai.runtime.LocalGgufRuntime.MAX_CONTEXT_SIZE
                ),
                interactionMode = interactionMode.name
            )
        )

        if (interactionMode != InteractionMode.SEARCH) {
            logModeExecution(interactionMode, enabledConnId, trimmed, genResult.providerName, connCount, devCount)
        }

        val assistantMessage = MessageEntity(
            conversationId = conversationId,
            role = "assistant",
            content = genResult.content,
            providerUsed = genResult.providerName,
            isOnline = false,
            timestamp = System.currentTimeMillis(),
            sourcesJson = org.json.JSONArray(genResult.sourcesUsed).toString(),
            confidence = genResult.confidence,
            operatingMode = interactionMode.name
        )
        database.messageDao().insertMessage(assistantMessage)
        updateConversationMeta(conversationId, interactionMode)

        assistantMessage
    }

    private suspend fun handleDirectMemoryCommand(
        conversationId: String,
        trimmed: String,
        interactionMode: InteractionMode
    ): MessageEntity? {
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("remember that ") || lower.startsWith("remember: ")) {
            val fact = trimmed.substringAfter("remember that ").substringAfter("remember: ").trim()
            val key = fact.take(24).replace(Regex("[^a-zA-Z0-9 ]"), "").trim().replace(" ", "_").lowercase()
            val newMemory = MemoryEntity(
                category = "PERSONAL_FACT",
                key = key.ifBlank { "user_note_${System.currentTimeMillis() % 1000}" },
                content = fact,
                importance = 5,
                sourceMode = interactionMode.name
            )
            database.memoryDao().insertMemory(newMemory)

            val reply = "Affirmative. I have saved this permanently to your **Personal Memory Vault**:\n\n" +
                "• **Key:** `${newMemory.key}`\n" +
                "• **Content:** \"$fact\"\n\n" +
                "Stored strictly on-device in Room and reflected in your Personal Knowledge Profile."
            val assistantMsg = MessageEntity(
                conversationId = conversationId,
                role = "assistant",
                content = reply,
                providerUsed = "ATLAS Memory Subsystem",
                isOnline = false,
                timestamp = System.currentTimeMillis(),
                sourcesJson = "[\"Personal Memory Store\"]",
                confidence = 1.0f,
                operatingMode = interactionMode.name
            )
            database.messageDao().insertMessage(assistantMsg)
            updateConversationMeta(conversationId, interactionMode)
            return assistantMsg
        }

        if (lower.startsWith("forget ") || lower.startsWith("delete memory ")) {
            val target = trimmed.substringAfter("forget ").substringAfter("delete memory ").trim()
            val matched = database.memoryDao().searchMemories(target)
            if (matched.isNotEmpty()) {
                for (m in matched) {
                    database.memoryDao().deleteMemory(m.id)
                }
                val reply = "Confirmed. I have removed ${matched.size} matching record(s) from your memory vault regarding \"$target\"."
                val assistantMsg = MessageEntity(
                    conversationId = conversationId,
                    role = "assistant",
                    content = reply,
                    providerUsed = "ATLAS Memory Subsystem",
                    isOnline = false,
                    timestamp = System.currentTimeMillis(),
                    sourcesJson = "[\"Memory Removal Confirmation\"]",
                    confidence = 1.0f,
                    operatingMode = interactionMode.name
                )
                database.messageDao().insertMessage(assistantMsg)
                updateConversationMeta(conversationId, interactionMode)
                return assistantMsg
            }
        }
        return null
    }

    private data class UnifiedContextResult(
        val contextInfo: String,
        val primaryConnectionId: String?,
        val connectionCount: Int,
        val deviceCount: Int
    )

    private suspend fun buildUnifiedModeContext(
        trimmed: String,
        interactionMode: InteractionMode
    ): UnifiedContextResult {
        val enabledConnections = if (interactionMode == InteractionMode.CONNECTION || interactionMode == InteractionMode.FULL_ACCESS) {
            try {
                database.toolConnectionDao().getEnabledConnections()
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val registeredDevices = if (interactionMode == InteractionMode.FULL_ACCESS) {
            try {
                database.deviceRegistryDao().getAllDevicesList()
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val contextInfo = buildString {
            append("Active ATLAS Interaction Mode: ${interactionMode.label}\n")
            if (enabledConnections.isNotEmpty()) {
                append("Configured Enabled Connections (${enabledConnections.size}):\n")
                for (c in enabledConnections.take(5)) {
                    append("- [${c.connectionType}] ${c.name} -> ${c.baseUrlOrTarget} (Status: ${c.status})\n")
                }
            }
            if (registeredDevices.isNotEmpty()) {
                append("Registered Control Devices (${registeredDevices.size}):\n")
                for (d in registeredDevices.take(4)) {
                    append("- [${d.platform}] ${d.deviceName} (${d.trustStatus}, Role: ${d.role})\n")
                }
            }
        }
        return UnifiedContextResult(
            contextInfo = contextInfo,
            primaryConnectionId = enabledConnections.firstOrNull()?.id,
            connectionCount = enabledConnections.size,
            deviceCount = registeredDevices.size
        )
    }

    private suspend fun logModeExecution(
        interactionMode: InteractionMode,
        connectionId: String?,
        trimmed: String,
        providerName: String,
        connectionCount: Int,
        deviceCount: Int
    ) {
        try {
            database.toolExecutionLogDao().insertLog(
                ToolExecutionLogEntity(
                    connectionId = connectionId,
                    toolName = "ATLAS_${interactionMode.name}_RUNTIME",
                    operatingMode = interactionMode.name,
                    requestSummary = trimmed.take(120),
                    responseSummary = "Evaluated locally via $providerName (Connections=$connectionCount, Devices=$deviceCount)",
                    status = "SUCCESS",
                    requiresConfirmation = false,
                    wasConfirmedByUser = true
                )
            )
        } catch (_: Exception) {
            // Do not block chat if telemetry logging fails
        }
    }

    private suspend fun updateConversationMeta(
        conversationId: String,
        mode: InteractionMode,
        firstUserPrompt: String? = null
    ) {
        val conv = database.conversationDao().getConversationById(conversationId)
        if (conv != null) {
            val isGenericTitle = conv.title.startsWith("Session ") ||
                conv.title.startsWith("Conversation ") ||
                conv.title == "New Conversation"
            val updatedTitle = if (isGenericTitle && !firstUserPrompt.isNullOrBlank()) {
                deriveConversationTitle(firstUserPrompt)
            } else {
                conv.title
            }
            database.conversationDao().updateConversation(
                conv.copy(
                    title = updatedTitle,
                    updatedAt = System.currentTimeMillis(),
                    activeMode = mode.name
                )
            )
        }
    }

    private fun deriveConversationTitle(prompt: String): String {
        val singleLine = prompt.replace(Regex("\\s+"), " ").trim()
        if (singleLine.length <= 44) return singleLine
        val cut = singleLine.take(44)
        val lastSpace = cut.lastIndexOf(' ')
        return (if (lastSpace > 18) cut.substring(0, lastSpace) else cut).trimEnd() + "…"
    }
}
