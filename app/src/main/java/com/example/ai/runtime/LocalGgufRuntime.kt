package com.example.ai.runtime

import android.os.Build
import android.os.Debug
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.ladenthin.llama.LlamaIterator
import net.ladenthin.llama.LlamaModel
import net.ladenthin.llama.parameters.InferenceParameters
import net.ladenthin.llama.parameters.ModelParameters
import java.io.File
import java.io.FileInputStream

data class RuntimeMetrics(
    val modelLoadDurationMs: Long = 0L,
    val memoryBeforeLoadMb: Long = 0L,
    val memoryAfterLoadMb: Long = 0L,
    val memoryIncreaseMb: Long = 0L,
    val timeToFirstTokenMs: Long = 0L,
    val tokensPerSecond: Double = 0.0,
    val totalTokens: Int = 0,
    val totalGenerationDurationMs: Long = 0L,
    val peakMemoryDuringInferenceMb: Long = 0L,
    val memoryAfterUnloadMb: Long = 0L,
    val lastError: String? = null
) {
    val loadTimeMs: Long get() = modelLoadDurationMs
    val peakMemoryMb: Long get() = peakMemoryDuringInferenceMb
}

data class GenerationChunk(
    val tokenText: String,
    val isComplete: Boolean,
    val wasCancelled: Boolean = false,
    val metrics: RuntimeMetrics? = null
)

data class ModelLoadResult(
    val success: Boolean,
    val modelName: String,
    val loadTimeMs: Long,
    val memoryUsedMb: Long,
    val memoryBeforeMb: Long = 0L,
    val memoryAfterMb: Long = 0L,
    val errorMessage: String? = null
)

class LocalGgufRuntime {

    private val inferenceMutex = Mutex()

    @Volatile
    private var llamaModel: LlamaModel? = null

    @Volatile
    private var activeIterator: LlamaIterator? = null

    @Volatile
    var activeModelPath: String? = null
        private set

    @Volatile
    var activeModelName: String? = null
        private set

    @Volatile
    var isActivelyGenerating: Boolean = false
        private set

    @Volatile
    private var cancelRequested: Boolean = false

    val isModelLoaded: Boolean
        get() = llamaModel != null

    @Volatile
    var lastMetrics: RuntimeMetrics = RuntimeMetrics()
        private set

    fun isNativeAbiSupported(): Boolean {
        val supported = Build.SUPPORTED_ABIS.orEmpty()
        return supported.any { it == "arm64-v8a" || it == "x86_64" }
    }

    fun requestCancelGeneration() {
        cancelRequested = true
        runCatching { activeIterator?.cancel() }
    }

    @Synchronized
    fun loadModel(
        modelFile: File,
        threads: Int = recommendedThreadCount(),
        contextSize: Int = DEFAULT_CONTEXT_SIZE
    ): ModelLoadResult {
        if (!isNativeAbiSupported()) {
            val abis = Build.SUPPORTED_ABIS.joinToString()
            val err = "Native GGUF engine requires 64-bit ABI (arm64-v8a or x86_64); device reported [$abis]. Running in Degraded Knowledge Mode."
            lastMetrics = lastMetrics.copy(lastError = err)
            return ModelLoadResult(
                success = false,
                modelName = modelFile.name,
                loadTimeMs = 0L,
                memoryUsedMb = 0L,
                errorMessage = err
            )
        }

        if (!modelFile.exists() || !modelFile.isFile || !modelFile.canRead() || modelFile.length() < MIN_GGUF_HEADER_BYTES) {
            val err = "GGUF model file is missing, unreadable, or incomplete (${modelFile.length()} bytes) at ${modelFile.absolutePath}."
            lastMetrics = lastMetrics.copy(lastError = err)
            return ModelLoadResult(
                success = false,
                modelName = modelFile.name,
                loadTimeMs = 0L,
                memoryUsedMb = 0L,
                errorMessage = err
            )
        }

        if (!hasValidGgufMagic(modelFile)) {
            val err = "Invalid or corrupt GGUF file header for ${modelFile.name} (missing GGUF magic bytes)."
            lastMetrics = lastMetrics.copy(lastError = err)
            return ModelLoadResult(
                success = false,
                modelName = modelFile.name,
                loadTimeMs = 0L,
                memoryUsedMb = 0L,
                errorMessage = err
            )
        }

        // Already loaded for same file
        if (llamaModel != null && activeModelPath == modelFile.absolutePath) {
            return ModelLoadResult(
                success = true,
                modelName = modelFile.name,
                loadTimeMs = lastMetrics.modelLoadDurationMs,
                memoryUsedMb = lastMetrics.memoryIncreaseMb,
                memoryBeforeMb = lastMetrics.memoryBeforeLoadMb,
                memoryAfterMb = lastMetrics.memoryAfterLoadMb
            )
        }

        unloadModel()

        val startTime = System.currentTimeMillis()
        val memBefore = getProcessMemoryMb()

        return try {
            val params = ModelParameters()
                .setModel(modelFile.absolutePath)
                .setThreads(threads.coerceIn(1, 8))
                .setCtxSize(contextSize.coerceIn(MIN_CONTEXT_SIZE, MAX_CONTEXT_SIZE))
                .setOffline(true)

            val model = LlamaModel(params)
            llamaModel = model
            activeModelPath = modelFile.absolutePath
            activeModelName = modelFile.name

            val loadTime = System.currentTimeMillis() - startTime
            val memAfter = getProcessMemoryMb()
            val memDelta = (memAfter - memBefore).coerceAtLeast(0L)

            lastMetrics = lastMetrics.copy(
                modelLoadDurationMs = loadTime,
                memoryBeforeLoadMb = memBefore,
                memoryAfterLoadMb = memAfter,
                memoryIncreaseMb = memDelta,
                lastError = null
            )

            Log.i(TAG, "Model ${modelFile.name} loaded in ${loadTime}ms (RAM: ${memBefore}MB -> ${memAfter}MB, +${memDelta}MB)")

            ModelLoadResult(
                success = true,
                modelName = modelFile.name,
                loadTimeMs = loadTime,
                memoryUsedMb = memDelta,
                memoryBeforeMb = memBefore,
                memoryAfterMb = memAfter
            )
        } catch (e: Throwable) {
            llamaModel = null
            activeModelPath = null
            activeModelName = null
            val loadErr = e.localizedMessage ?: e.javaClass.simpleName
            lastMetrics = lastMetrics.copy(
                modelLoadDurationMs = System.currentTimeMillis() - startTime,
                memoryBeforeLoadMb = memBefore,
                memoryAfterLoadMb = getProcessMemoryMb(),
                lastError = loadErr
            )
            Log.e(TAG, "Failed to load GGUF model: $loadErr", e)
            ModelLoadResult(
                success = false,
                modelName = modelFile.name,
                loadTimeMs = System.currentTimeMillis() - startTime,
                memoryUsedMb = 0L,
                errorMessage = loadErr
            )
        }
    }

    @Synchronized
    fun unloadModel() {
        requestCancelGeneration()
        runCatching { activeIterator?.close() }
        activeIterator = null
        try {
            llamaModel?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing LlamaModel: ${e.message}")
        } finally {
            llamaModel = null
            activeModelPath = null
            activeModelName = null
            isActivelyGenerating = false
            cancelRequested = false
            System.gc()
            val memAfterUnload = getProcessMemoryMb()
            lastMetrics = lastMetrics.copy(memoryAfterUnloadMb = memAfterUnload)
            Log.i(TAG, "Model unloaded. Process RAM after GC: ${memAfterUnload}MB")
        }
    }

    suspend fun generateSync(
        prompt: String,
        maxTokens: Int = 256,
        temperature: Float = 0.7f,
        topP: Float = 0.9f
    ): Pair<String, RuntimeMetrics> = withContext(Dispatchers.IO) {
        if (prompt.isBlank()) {
            throw IllegalArgumentException("Prompt must not be blank for local GGUF inference.")
        }

        inferenceMutex.withLock {
            val model = llamaModel ?: throw IllegalStateException("No built-in GGUF model is loaded into runtime.")

            cancelRequested = false
            isActivelyGenerating = true
            val startTime = System.currentTimeMillis()
            var firstTokenMs = 0L
            var tokenCount = 0
            val sb = StringBuilder()
            val memBefore = getProcessMemoryMb()
            var peakMem = memBefore

            val inferenceParams = buildInferenceParameters(
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = temperature,
                topP = topP,
                stream = false
            )

            try {
                model.generate(inferenceParams).use { iterable ->
                    val iterator = iterable.iterator()
                    activeIterator = iterator
                    try {
                        while (iterator.hasNext()) {
                            currentCoroutineContext().ensureActive()
                            if (cancelRequested) {
                                iterator.cancel()
                                throw CancellationException("Generation cancelled by owner.")
                            }
                            val output = iterator.next()
                            if (tokenCount == 0) {
                                firstTokenMs = System.currentTimeMillis() - startTime
                            }
                            tokenCount++
                            sb.append(output.text)

                            if (tokenCount % 10 == 0) {
                                val currentMem = getProcessMemoryMb()
                                if (currentMem > peakMem) peakMem = currentMem
                            }

                            if (output.stop || containsStopMarker(sb)) break
                        }
                    } finally {
                        if (cancelRequested) {
                            runCatching { iterator.cancel() }
                        }
                        runCatching { iterator.close() }
                        activeIterator = null
                    }
                }
            } catch (e: CancellationException) {
                Log.i(TAG, "Generation cancelled after $tokenCount tokens.")
                lastMetrics = lastMetrics.copy(lastError = "Cancelled by owner")
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Inference error: ${e.message}", e)
                lastMetrics = lastMetrics.copy(lastError = e.localizedMessage ?: e.javaClass.simpleName)
                throw e
            } finally {
                activeIterator = null
                isActivelyGenerating = false
                cancelRequested = false
            }

            val totalTime = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            val tokensPerSec = (tokenCount.toDouble() * 1000.0) / totalTime
            val currentMem = getProcessMemoryMb()
            if (currentMem > peakMem) peakMem = currentMem

            val metrics = lastMetrics.copy(
                timeToFirstTokenMs = firstTokenMs,
                tokensPerSecond = tokensPerSec,
                totalTokens = tokenCount,
                totalGenerationDurationMs = totalTime,
                peakMemoryDuringInferenceMb = peakMem,
                lastError = null
            )
            lastMetrics = metrics
            Pair(stripStopMarkers(sb.toString()).trim(), metrics)
        }
    }

    fun generateStreaming(
        prompt: String,
        maxTokens: Int = 256,
        temperature: Float = 0.7f,
        topP: Float = 0.9f
    ): Flow<GenerationChunk> = flow {
        if (prompt.isBlank()) {
            throw IllegalArgumentException("Prompt must not be blank for local GGUF streaming inference.")
        }

        inferenceMutex.withLock {
            val model = llamaModel ?: throw IllegalStateException("No built-in GGUF model is loaded into runtime.")

            cancelRequested = false
            isActivelyGenerating = true
            val startTime = System.currentTimeMillis()
            var firstTokenMs = 0L
            var tokenCount = 0
            val accumulated = StringBuilder()
            val memBefore = getProcessMemoryMb()
            var peakMem = memBefore
            var cancelled = false

            val inferenceParams = buildInferenceParameters(
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = temperature,
                topP = topP,
                stream = true
            )

            try {
                model.generate(inferenceParams).use { iterable ->
                    val iterator = iterable.iterator()
                    activeIterator = iterator
                    try {
                        while (iterator.hasNext()) {
                            currentCoroutineContext().ensureActive()
                            if (cancelRequested) {
                                cancelled = true
                                iterator.cancel()
                                break
                            }
                            val output = iterator.next()
                            if (tokenCount == 0) {
                                firstTokenMs = System.currentTimeMillis() - startTime
                            }
                            tokenCount++
                            accumulated.append(output.text)
                            emit(GenerationChunk(tokenText = output.text, isComplete = false))

                            if (tokenCount % 10 == 0) {
                                val currentMem = getProcessMemoryMb()
                                if (currentMem > peakMem) peakMem = currentMem
                            }

                            if (output.stop || containsStopMarker(accumulated)) break
                        }
                    } finally {
                        if (cancelled || cancelRequested) {
                            runCatching { iterator.cancel() }
                        }
                        runCatching { iterator.close() }
                        activeIterator = null
                    }
                }
            } catch (ce: CancellationException) {
                cancelled = true
                runCatching { activeIterator?.cancel() }
                throw ce
            } catch (t: Throwable) {
                lastMetrics = lastMetrics.copy(lastError = t.localizedMessage ?: t.javaClass.simpleName)
                throw t
            } finally {
                activeIterator = null
                isActivelyGenerating = false
                cancelRequested = false
            }

            val totalTime = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            val tokensPerSec = (tokenCount.toDouble() * 1000.0) / totalTime
            val currentMem = getProcessMemoryMb()
            if (currentMem > peakMem) peakMem = currentMem

            val finalMetrics = lastMetrics.copy(
                timeToFirstTokenMs = firstTokenMs,
                tokensPerSecond = tokensPerSec,
                totalTokens = tokenCount,
                totalGenerationDurationMs = totalTime,
                peakMemoryDuringInferenceMb = peakMem,
                lastError = if (cancelled) "Stopped by owner" else null
            )
            lastMetrics = finalMetrics

            emit(GenerationChunk(tokenText = "", isComplete = true, wasCancelled = cancelled, metrics = finalMetrics))
        }
    }.flowOn(Dispatchers.IO)

    private fun buildInferenceParameters(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        stream: Boolean
    ): InferenceParameters {
        return InferenceParameters.of(prompt)
            .withNPredict(maxTokens.coerceIn(16, 2048))
            .withTemperature(temperature.coerceIn(0.0f, 1.5f))
            .withTopP(topP.coerceIn(0.1f, 1.0f))
            .withStream(stream)
            .withStopStrings(*STOP_SEQUENCES)
    }

    private fun hasValidGgufMagic(file: File): Boolean {
        return try {
            FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                if (input.read(magic) < 4) return false
                String(magic, Charsets.US_ASCII) == GGUF_MAGIC
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun containsStopMarker(sb: StringBuilder): Boolean {
        val tail = if (sb.length > 48) sb.substring(sb.length - 48) else sb.toString()
        return STOP_SEQUENCES.any { tail.contains(it) }
    }

    private fun stripStopMarkers(text: String): String {
        var result = text
        for (marker in STOP_SEQUENCES) {
            result = result.substringBefore(marker)
        }
        return result
    }

    fun getProcessMemoryMb(): Long {
        return try {
            val pssKb = Debug.getPss()
            if (pssKb > 0) {
                pssKb / 1024L
            } else {
                readProcVmRssMb()
                    ?: (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L)
            }
        } catch (_: Throwable) {
            (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L)
        }
    }

    private fun readProcVmRssMb(): Long? {
        return runCatching {
            val statusFile = File("/proc/self/status")
            if (!statusFile.exists()) return null
            statusFile.useLines { lines ->
                lines.firstOrNull { it.startsWith("VmRSS:") }
                    ?.substringAfter("VmRSS:")
                    ?.trim()
                    ?.substringBefore(" ")
                    ?.toLongOrNull()
                    ?.div(1024L)
            }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "LocalGgufRuntime"
        private const val GGUF_MAGIC = "GGUF"
        private const val MIN_GGUF_HEADER_BYTES = 24L
        const val DEFAULT_CONTEXT_SIZE = 2048
        const val MIN_CONTEXT_SIZE = 512
        const val MAX_CONTEXT_SIZE = 4096
        val STOP_SEQUENCES = arrayOf("<|im_end|>", "<|endoftext|>", "<|end_of_text|>", "</s>")

        fun recommendedThreadCount(): Int {
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            return (cores / 2).coerceIn(2, 4)
        }

        @Volatile
        private var INSTANCE: LocalGgufRuntime? = null

        fun getInstance(): LocalGgufRuntime {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: LocalGgufRuntime().also { INSTANCE = it }
            }
        }
    }
}
