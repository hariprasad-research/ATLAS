package com.example.ai

data class ChatMessage(
    val role: String, // "user", "assistant", "system"
    val content: String
)

data class GenerationRequest(
    val messages: List<ChatMessage>,
    val contextInfo: String = "",
    val systemPromptOverride: String? = null,
    val temperature: Float = 0.7f,
    val maxTokens: Int = 256,
    val contextSize: Int = 2048,
    val interactionMode: String = "SEARCH"
)

data class GenerationResult(
    val content: String,
    val providerName: String,
    val isOnline: Boolean = false,
    val isGenuineNeuralInference: Boolean = false,
    val sourcesUsed: List<String> = emptyList(),
    val confidence: Float = 1.0f,
    val latencyMs: Long = 0L,
    val wasCancelled: Boolean = false,
    val error: String? = null,
    val modelId: String? = null,
    val modelName: String? = null,
    val tokensGenerated: Int = 0,
    val tokensPerSecond: Double = 0.0,
    val peakMemoryMb: Long = 0L,
    val activeSkillIds: List<String> = emptyList()
)

data class ProviderAvailability(
    val isAvailable: Boolean,
    val reason: String,
    val latencyMs: Long = 0L,
    val readiness: CoreAiReadiness = if (isAvailable) CoreAiReadiness.LOADED else CoreAiReadiness.DEGRADED_KNOWLEDGE_ONLY
)

enum class CoreAiReadiness {
    PROVISIONING,
    VERIFYING,
    READY_STANDBY,
    LOADING,
    LOADED,
    GENERATING,
    DEGRADED_KNOWLEDGE_ONLY,
    ERROR
}

sealed class StreamingGenerationEvent {
    data class Token(val text: String, val accumulatedText: String) : StreamingGenerationEvent()
    data class Completed(val result: GenerationResult) : StreamingGenerationEvent()
}

interface AiProvider {
    val id: String
    val name: String
    val isOnline: Boolean

    suspend fun checkAvailability(): ProviderAvailability
    suspend fun generate(request: GenerationRequest): GenerationResult
}
