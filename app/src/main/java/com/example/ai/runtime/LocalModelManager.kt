package com.example.ai.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import net.ladenthin.llama.GgufInspector
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

enum class ModelRuntimeStatus {
    PROVISIONING,
    READY_STANDBY,
    LOADING,
    LOADED_ACTIVE,
    ACTIVELY_GENERATING,
    UNAVAILABLE_DEGRADED,
    ERROR
}

data class ManagedModel(
    val id: String = BUILTIN_MODEL_ID,
    val name: String = BUILTIN_MODEL_NAME,
    val family: String = "SmolLM2",
    val architecture: String = "Llama",
    val parameterCount: String = "360M",
    val quantization: String = "Q4_K_M",
    val fileSizeBytes: Long = BUILTIN_MODEL_SIZE_BYTES,
    val minRamMb: Long = BUILTIN_MIN_RAM_MB,
    val assetPath: String = BUILTIN_ASSET_PATH,
    val expectedSha256: String = BUILTIN_EXPECTED_SHA256,
    val license: String = "Apache-2.0",
    val status: ModelRuntimeStatus = ModelRuntimeStatus.READY_STANDBY,
    val provisionedBytes: Long = 0L,
    val actualSha256: String? = null,
    val isChecksumVerified: Boolean? = null,
    val ggufVersion: Int? = null,
    val tensorCount: Long? = null,
    val contextLength: Long? = null,
    val detectedArchitecture: String? = null,
    val measuredLoadTimeMs: Long? = null,
    val measuredMemoryBeforeMb: Long? = null,
    val measuredMemoryAfterMb: Long? = null,
    val measuredMemoryIncreaseMb: Long? = null,
    val measuredPeakRamMb: Long? = null,
    val measuredTokensPerSec: Double? = null,
    val lastError: String? = null
) {
    companion object {
        const val BUILTIN_MODEL_ID = "smollm2_360m"
        const val BUILTIN_MODEL_NAME = "ATLAS Core SmolLM2 360M"
        const val BUILTIN_MODEL_SIZE_BYTES = 270_590_880L
        const val BUILTIN_MIN_RAM_MB = 850L
        const val BUILTIN_ASSET_PATH = "models/smollm2_360m.gguf"
        const val BUILTIN_EXPECTED_SHA256 = "2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2"
    }
}

/**
 * Manages the single built-in ATLAS CORE GGUF model bundled inside app assets.
 * Zero external download URLs or remote model repositories are present.
 */
class LocalModelManager(
    private val context: Context,
    val runtime: LocalGgufRuntime = LocalGgufRuntime.getInstance()
) {
    private val modelsDir: File = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    private val _builtInModelState = MutableStateFlow(inspectInitialState())
    val builtInModelState: StateFlow<ManagedModel> = _builtInModelState.asStateFlow()

    val isReadyForInference: Boolean
        get() = runtime.isModelLoaded

    fun getBuiltInModelFile(): File = File(modelsDir, "${ManagedModel.BUILTIN_MODEL_ID}.gguf")

    fun hasLoadableModelSource(): Boolean {
        val file = getBuiltInModelFile()
        return assetExists() || (file.exists() && file.length() == ManagedModel.BUILTIN_MODEL_SIZE_BYTES)
    }

    private fun inspectInitialState(): ManagedModel {
        val file = getBuiltInModelFile()
        val hasAsset = assetExists()
        return if (file.exists()) {
            val len = file.length()
            val parsedHeader = inspectGgufHeader(file)
            val sizeValid = len == ManagedModel.BUILTIN_MODEL_SIZE_BYTES
            val isLoaded = runtime.activeModelPath == file.absolutePath
            when {
                !parsedHeader.isValid || !sizeValid -> {
                    ManagedModel(
                        status = ModelRuntimeStatus.ERROR,
                        provisionedBytes = len,
                        isChecksumVerified = false,
                        ggufVersion = parsedHeader.version,
                        tensorCount = parsedHeader.tensorCount,
                        contextLength = parsedHeader.contextLength,
                        detectedArchitecture = parsedHeader.architecture,
                        lastError = "Corrupt or incomplete GGUF file on disk ($len / ${ManagedModel.BUILTIN_MODEL_SIZE_BYTES} bytes, headerValid=${parsedHeader.isValid})."
                    )
                }
                isLoaded && runtime.isActivelyGenerating -> ManagedModel(
                    status = ModelRuntimeStatus.ACTIVELY_GENERATING,
                    provisionedBytes = len,
                    ggufVersion = parsedHeader.version,
                    tensorCount = parsedHeader.tensorCount,
                    contextLength = parsedHeader.contextLength,
                    detectedArchitecture = parsedHeader.architecture ?: "Llama"
                )
                isLoaded -> ManagedModel(
                    status = ModelRuntimeStatus.LOADED_ACTIVE,
                    provisionedBytes = len,
                    ggufVersion = parsedHeader.version,
                    tensorCount = parsedHeader.tensorCount,
                    contextLength = parsedHeader.contextLength,
                    detectedArchitecture = parsedHeader.architecture ?: "Llama"
                )
                else -> ManagedModel(
                    status = ModelRuntimeStatus.READY_STANDBY,
                    provisionedBytes = len,
                    ggufVersion = parsedHeader.version,
                    tensorCount = parsedHeader.tensorCount,
                    contextLength = parsedHeader.contextLength,
                    detectedArchitecture = parsedHeader.architecture ?: "Llama"
                )
            }
        } else if (hasAsset) {
            ManagedModel(status = ModelRuntimeStatus.READY_STANDBY)
        } else {
            ManagedModel(
                status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED,
                lastError = "GGUF model unavailable: ${ManagedModel.BUILTIN_ASSET_PATH} asset is absent. Degraded Local Knowledge Mode active."
            )
        }
    }

    fun assetExists(): Boolean {
        return try {
            val dir = ManagedModel.BUILTIN_ASSET_PATH.substringBeforeLast("/", "")
            val fileName = ManagedModel.BUILTIN_ASSET_PATH.substringAfterLast("/")
            val list = context.assets.list(dir)
            list?.contains(fileName) == true
        } catch (_: Exception) {
            false
        }
    }

    fun checkHardwareCompatibility(): Pair<Boolean, String> {
        if (!runtime.isNativeAbiSupported()) {
            return Pair(false, "32-bit CPU detected; native GGUF inference requires 64-bit (arm64-v8a or x86_64).")
        }
        val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return Pair(false, "Unable to query system memory service.")
        val memInfo = ActivityManager.MemoryInfo()
        actManager.getMemoryInfo(memInfo)
        val availRamMb = memInfo.availMem / (1024 * 1024)
        val minRam = _builtInModelState.value.minRamMb

        return if (availRamMb < minRam) {
            Pair(false, "Low RAM: ${availRamMb} MB available (Recommended: >= ${minRam} MB).")
        } else {
            Pair(true, "Compatible: ${availRamMb} MB RAM free (Recommended: ${minRam} MB).")
        }
    }

    fun checkStorageAvailability(): Pair<Boolean, String> {
        val modelSize = _builtInModelState.value.fileSizeBytes
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeBytes = stat.availableBlocksLong * stat.blockSizeLong
        val requiredBytes = modelSize + (64L * 1024 * 1024) // 64 MB buffer

        val freeMb = freeBytes / (1024 * 1024)
        val requiredMb = requiredBytes / (1024 * 1024)

        return if (freeBytes < requiredBytes) {
            Pair(false, "Insufficient internal storage: ${freeMb} MB free < ${requiredMb} MB required.")
        } else {
            Pair(true, "Storage OK: ${freeMb} MB free (Built-in model: ${modelSize / (1024 * 1024)} MB).")
        }
    }

    /**
     * Ensures the built-in GGUF model asset is unpacked atomically from APK assets to filesDir/models/
     * and integrity-checked via SHA-256 and GGUF header inspection. Runs 100% offline.
     * Never returns a corrupt, truncated, or checksum-mismatched file.
     */
    suspend fun ensureModelProvisioned(verifyHash: Boolean = true): File? = withContext(Dispatchers.IO) {
        val targetFile = getBuiltInModelFile()
        if (targetFile.exists()) {
            val len = targetFile.length()
            val header = inspectGgufHeader(targetFile)
            val sizeValid = len == ManagedModel.BUILTIN_MODEL_SIZE_BYTES
            if (!header.isValid || !sizeValid) {
                val corruptMsg = "Corrupt or truncated GGUF file detected ($len / ${ManagedModel.BUILTIN_MODEL_SIZE_BYTES} bytes, headerValid=${header.isValid})."
                if (assetExists()) {
                    Log.w(TAG, "$corruptMsg Deleting corrupt copy before clean asset extraction.")
                    targetFile.delete()
                } else {
                    _builtInModelState.update {
                        it.copy(
                            status = ModelRuntimeStatus.ERROR,
                            provisionedBytes = len,
                            isChecksumVerified = false,
                            ggufVersion = header.version,
                            tensorCount = header.tensorCount,
                            contextLength = header.contextLength,
                            detectedArchitecture = header.architecture,
                            lastError = corruptMsg
                        )
                    }
                    return@withContext null
                }
            } else {
                val mustHash = verifyHash || _builtInModelState.value.actualSha256 == null
                val hash = if (mustHash) calculateSha256(targetFile) else _builtInModelState.value.actualSha256
                val verified = hash?.equals(ManagedModel.BUILTIN_EXPECTED_SHA256, ignoreCase = true) == true
                if (!verified) {
                    val mismatchMsg = "Built-in GGUF SHA-256 checksum mismatch (expected ${ManagedModel.BUILTIN_EXPECTED_SHA256.take(12)}..., got ${hash?.take(12) ?: "none"}...)."
                    if (assetExists()) {
                        Log.w(TAG, "$mismatchMsg Removing invalid file to re-extract from assets.")
                        targetFile.delete()
                    } else {
                        _builtInModelState.update {
                            it.copy(
                                status = ModelRuntimeStatus.ERROR,
                                provisionedBytes = len,
                                actualSha256 = hash,
                                isChecksumVerified = false,
                                ggufVersion = header.version,
                                tensorCount = header.tensorCount,
                                contextLength = header.contextLength,
                                detectedArchitecture = header.architecture,
                                lastError = mismatchMsg
                            )
                        }
                        return@withContext null
                    }
                } else {
                    _builtInModelState.update {
                        it.copy(
                            status = if (runtime.isModelLoaded) ModelRuntimeStatus.LOADED_ACTIVE else ModelRuntimeStatus.READY_STANDBY,
                            provisionedBytes = len,
                            actualSha256 = hash,
                            isChecksumVerified = true,
                            ggufVersion = header.version,
                            tensorCount = header.tensorCount,
                            contextLength = header.contextLength,
                            detectedArchitecture = header.architecture ?: it.architecture,
                            lastError = null
                        )
                    }
                    return@withContext targetFile
                }
            }
        }

        if (!assetExists()) {
            _builtInModelState.update {
                it.copy(
                    status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED,
                    provisionedBytes = 0L,
                    isChecksumVerified = null,
                    lastError = "Built-in GGUF weights not present in assets (${ManagedModel.BUILTIN_ASSET_PATH}); Degraded Local Knowledge Mode active."
                )
            }
            return@withContext null
        }

        val (storageOk, storageMsg) = checkStorageAvailability()
        if (!storageOk) {
            _builtInModelState.update {
                it.copy(status = ModelRuntimeStatus.ERROR, lastError = storageMsg)
            }
            return@withContext null
        }

        _builtInModelState.update { it.copy(status = ModelRuntimeStatus.PROVISIONING, lastError = null) }
        val partFile = File(modelsDir, "${ManagedModel.BUILTIN_MODEL_ID}.gguf.part")

        return@withContext try {
            context.assets.open(ManagedModel.BUILTIN_ASSET_PATH).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                throw IllegalStateException("Failed to finalize extracted built-in GGUF file.")
            }

            val hash = calculateSha256(targetFile)
            val verified = hash.equals(ManagedModel.BUILTIN_EXPECTED_SHA256, ignoreCase = true)
            val header = inspectGgufHeader(targetFile)
            val validFile = verified && header.isValid && targetFile.length() == ManagedModel.BUILTIN_MODEL_SIZE_BYTES

            _builtInModelState.update {
                it.copy(
                    status = if (validFile) ModelRuntimeStatus.READY_STANDBY else ModelRuntimeStatus.ERROR,
                    provisionedBytes = targetFile.length(),
                    actualSha256 = hash,
                    isChecksumVerified = verified && header.isValid,
                    ggufVersion = header.version,
                    tensorCount = header.tensorCount,
                    contextLength = header.contextLength,
                    detectedArchitecture = header.architecture ?: it.architecture,
                    lastError = when {
                        !verified -> "Built-in GGUF SHA-256 verification failed"
                        !header.isValid -> "Extracted file has invalid GGUF header"
                        targetFile.length() != ManagedModel.BUILTIN_MODEL_SIZE_BYTES -> "Extracted GGUF size mismatch"
                        else -> null
                    }
                )
            }
            Log.i(TAG, "Provisioned built-in GGUF model offline. Size=${targetFile.length()}, SHA256=$hash, Verified=$validFile")
            if (validFile) targetFile else null
        } catch (e: Exception) {
            partFile.delete()
            val err = e.localizedMessage ?: "Failed to unpack built-in GGUF weights"
            Log.e(TAG, "Asset provisioning error: $err", e)
            _builtInModelState.update {
                it.copy(status = ModelRuntimeStatus.ERROR, lastError = err)
            }
            null
        }
    }

    suspend fun loadBuiltInModel(preferredContextSize: Int = LocalGgufRuntime.DEFAULT_CONTEXT_SIZE): ModelLoadResult =
        withContext(Dispatchers.IO) {
            val file = ensureModelProvisioned(verifyHash = true)
            if (file == null || !file.exists()) {
                val msg = _builtInModelState.value.lastError ?: "Built-in model weights unavailable."
                return@withContext ModelLoadResult(
                    success = false,
                    modelName = ManagedModel.BUILTIN_MODEL_NAME,
                    loadTimeMs = 0L,
                    memoryUsedMb = 0L,
                    errorMessage = msg
                )
            }

            val (compatOk, compatMsg) = checkHardwareCompatibility()
            if (!runtime.isNativeAbiSupported()) {
                _builtInModelState.update {
                    it.copy(status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED, lastError = compatMsg)
                }
                return@withContext ModelLoadResult(
                    success = false,
                    modelName = ManagedModel.BUILTIN_MODEL_NAME,
                    loadTimeMs = 0L,
                    memoryUsedMb = 0L,
                    errorMessage = compatMsg
                )
            }

            _builtInModelState.update { it.copy(status = ModelRuntimeStatus.LOADING, lastError = null) }
            val clampedPreferred = preferredContextSize.coerceIn(
                LocalGgufRuntime.MIN_CONTEXT_SIZE,
                LocalGgufRuntime.MAX_CONTEXT_SIZE
            )
            val contextSize = if (compatOk) clampedPreferred else clampedPreferred.coerceAtMost(1024)
            val result = runtime.loadModel(file, contextSize = contextSize)

            if (result.success) {
                _builtInModelState.update {
                    it.copy(
                        status = ModelRuntimeStatus.LOADED_ACTIVE,
                        measuredLoadTimeMs = result.loadTimeMs,
                        measuredMemoryBeforeMb = result.memoryBeforeMb,
                        measuredMemoryAfterMb = result.memoryAfterMb,
                        measuredMemoryIncreaseMb = result.memoryUsedMb,
                        lastError = null
                    )
                }
            } else {
                _builtInModelState.update {
                    it.copy(
                        status = ModelRuntimeStatus.ERROR,
                        lastError = result.errorMessage
                    )
                }
            }
            result
        }

    fun unloadActiveModel() {
        runtime.unloadModel()
        _builtInModelState.value = inspectInitialState()
    }

    fun refreshStateFromDisk() {
        _builtInModelState.value = inspectInitialState()
    }

    fun setGeneratingState(isGenerating: Boolean) {
        _builtInModelState.update { current ->
            if (!runtime.isModelLoaded) current
            else current.copy(
                status = if (isGenerating) ModelRuntimeStatus.ACTIVELY_GENERATING else ModelRuntimeStatus.LOADED_ACTIVE
            )
        }
    }

    fun updateActiveGenerationMetrics(peakRamMb: Long, tokensPerSec: Double) {
        _builtInModelState.update {
            it.copy(
                measuredPeakRamMb = peakRamMb,
                measuredTokensPerSec = tokensPerSec
            )
        }
    }

    data class GgufParsedHeader(
        val isValid: Boolean,
        val version: Int? = null,
        val tensorCount: Long? = null,
        val architecture: String? = null,
        val contextLength: Long? = null
    )

    private fun inspectGgufHeader(file: File): GgufParsedHeader {
        if (!file.exists() || file.length() < 24) {
            return GgufParsedHeader(isValid = false)
        }
        try {
            val meta = GgufInspector.read(file.toPath())
            return GgufParsedHeader(
                isValid = true,
                version = meta.version,
                tensorCount = meta.tensorCount,
                architecture = meta.architecture.orElse(null),
                contextLength = if (meta.contextLength.isPresent) meta.contextLength.asLong else null
            )
        } catch (e: Throwable) {
            Log.d(TAG, "GgufInspector fallback: ${e.message}")
        }

        return try {
            FileInputStream(file).use { input ->
                val headerBytes = ByteArray(24)
                val read = input.read(headerBytes)
                if (read < 24) return GgufParsedHeader(isValid = false)

                val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
                val magic = ByteArray(4)
                buf.get(magic)
                if (String(magic, Charsets.US_ASCII) != "GGUF") return GgufParsedHeader(isValid = false)

                GgufParsedHeader(
                    isValid = true,
                    version = buf.int,
                    tensorCount = buf.long
                )
            }
        } catch (_: Exception) {
            GgufParsedHeader(isValid = false)
        }
    }

    private fun calculateSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            var bytesRead: Int
            while (input.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "LocalModelManager"
    }
}
