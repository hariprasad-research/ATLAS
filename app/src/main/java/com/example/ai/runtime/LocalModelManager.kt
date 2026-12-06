package com.example.ai.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.util.Log
import com.example.security.PermissionGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val id: String = AtlasModelManifest.canonical.modelId,
    val modelVersion: String = AtlasModelManifest.canonical.modelVersion,
    val name: String = AtlasModelManifest.canonical.displayName,
    val family: String = AtlasModelManifest.canonical.family,
    val architecture: String = "Llama",
    val parameterCount: String = AtlasModelManifest.canonical.parameterCount,
    val quantization: String = AtlasModelManifest.canonical.quantization,
    val fileSizeBytes: Long = AtlasModelManifest.canonical.fileSizeBytes,
    val minRamMb: Long = AtlasModelManifest.canonical.minRamMb,
    val storageMarginBytes: Long = AtlasModelManifest.canonical.storageMarginBytes,
    val assetPath: String = AtlasModelManifest.canonical.assetPath,
    val expectedSha256: String = AtlasModelManifest.canonical.sha256,
    val license: String = AtlasModelManifest.canonical.license,
    val sourceRepository: String = AtlasModelManifest.canonical.sourceRepository,
    val immutableCommit: String = AtlasModelManifest.canonical.immutableCommit,
    val deliveryMethod: ModelDeliveryMethod? = null,
    val sourceDetail: String? = null,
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
        val BUILTIN_MODEL_ID: String get() = AtlasModelManifest.canonical.modelId
        val BUILTIN_MODEL_NAME: String get() = AtlasModelManifest.canonical.displayName
        val BUILTIN_MODEL_SIZE_BYTES: Long get() = AtlasModelManifest.canonical.fileSizeBytes
        val BUILTIN_MIN_RAM_MB: Long get() = AtlasModelManifest.canonical.minRamMb
        val BUILTIN_STORAGE_MARGIN_BYTES: Long get() = AtlasModelManifest.canonical.storageMarginBytes
        val BUILTIN_ASSET_PATH: String get() = AtlasModelManifest.canonical.assetPath
        val BUILTIN_EXPECTED_SHA256: String get() = AtlasModelManifest.canonical.sha256
    }
}

/**
 * Manages the single verified ATLAS CORE GGUF model provisioned through the unified
 * [ModelAssetSource] abstraction (APK bundled asset or Play Asset Delivery install-time pack).
 * Operates strictly offline with atomic `.part` extraction, descriptor sync, and fail-closed checks.
 */
class LocalModelManager(
    private val context: Context,
    val runtime: LocalGgufRuntime = LocalGgufRuntime.getInstance(),
    val manifest: AtlasModelManifest = AtlasModelManifest.canonical,
    private val assetSource: ModelAssetSource = HybridModelAssetSource.createDefault(context),
    private val emergencyStopChecker: () -> Boolean = {
        runCatching { PermissionGate.getInstance(context).isEmergencyStopped() }.getOrDefault(false)
    }
) {
    private data class VerifiedFileStamp(
        val byteLength: Long,
        val lastModifiedMs: Long,
        val sha256: String
    )

    private val modelsDir: File = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }
    private val provisioningMutex = Mutex()

    @Volatile
    private var verifiedStamp: VerifiedFileStamp? = null

    init {
        cleanupLeftoverTempFiles()
    }

    private val _builtInModelState = MutableStateFlow(inspectInitialState())
    val builtInModelState: StateFlow<ManagedModel> = _builtInModelState.asStateFlow()

    val isReadyForInference: Boolean
        get() = runtime.isModelLoaded

    fun getBuiltInModelFile(): File = File(modelsDir, manifest.filename)

    fun getTempPartFile(): File = File(modelsDir, "${manifest.modelId}.gguf.part")

    private fun getBackupSwapFile(): File = File(modelsDir, "${manifest.modelId}.gguf.bak")

    private fun cleanupLeftoverTempFiles() {
        runCatching {
            val partFile = getTempPartFile()
            if (partFile.exists()) partFile.delete()
            val bakFile = getBackupSwapFile()
            if (bakFile.exists()) bakFile.delete()
        }
    }

    private fun defaultManagedModel(): ManagedModel = ManagedModel(
        id = manifest.modelId,
        modelVersion = manifest.modelVersion,
        name = manifest.displayName,
        family = manifest.family,
        parameterCount = manifest.parameterCount,
        quantization = manifest.quantization,
        fileSizeBytes = manifest.fileSizeBytes,
        minRamMb = manifest.minRamMb,
        storageMarginBytes = manifest.storageMarginBytes,
        assetPath = manifest.assetPath,
        expectedSha256 = manifest.sha256,
        license = manifest.license,
        sourceRepository = manifest.sourceRepository,
        immutableCommit = manifest.immutableCommit
    )

    fun hasLoadableModelSource(): Boolean {
        val file = getBuiltInModelFile()
        val diskValid = file.exists() &&
            file.length() == manifest.fileSizeBytes &&
            validateParsedHeader(inspectGgufHeader(file)) == null
        return probeAssetNow() is ModelAssetProbe.Available || diskValid
    }

    private fun probeAssetNow(): ModelAssetProbe = assetSource.probeNow(manifest)

    private suspend fun probeAssetSuspend(): ModelAssetProbe = assetSource.probe(manifest)

    private fun inspectInitialState(): ManagedModel {
        val file = getBuiltInModelFile()
        val probe = probeAssetNow()
        val base = defaultManagedModel().copy(
            deliveryMethod = (probe as? ModelAssetProbe.Available)?.deliveryMethod,
            sourceDetail = when (probe) {
                is ModelAssetProbe.Available -> probe.detail
                is ModelAssetProbe.Pending -> probe.detail
                is ModelAssetProbe.Unavailable -> probe.reason
            }
        )

        return if (file.exists()) {
            val len = file.length()
            val parsedHeader = inspectGgufHeader(file)
            val headerFailure = validateParsedHeader(parsedHeader)
            val sizeValid = len == manifest.fileSizeBytes
            val isLoaded = runtime.activeModelPath == file.absolutePath
            when {
                headerFailure != null || !sizeValid -> {
                    val reason = headerFailure
                        ?: "Corrupt or incomplete GGUF file on disk ($len / ${manifest.fileSizeBytes} bytes)."
                    base.copy(
                        status = ModelRuntimeStatus.ERROR,
                        provisionedBytes = len,
                        isChecksumVerified = false,
                        ggufVersion = parsedHeader.version,
                        tensorCount = parsedHeader.tensorCount,
                        contextLength = parsedHeader.contextLength,
                        detectedArchitecture = parsedHeader.architecture,
                        lastError = reason
                    )
                }
                isLoaded && runtime.isActivelyGenerating -> base.copy(
                    status = ModelRuntimeStatus.ACTIVELY_GENERATING,
                    provisionedBytes = len,
                    ggufVersion = parsedHeader.version,
                    tensorCount = parsedHeader.tensorCount,
                    contextLength = parsedHeader.contextLength,
                    detectedArchitecture = parsedHeader.architecture ?: base.architecture
                )
                isLoaded -> base.copy(
                    status = ModelRuntimeStatus.LOADED_ACTIVE,
                    provisionedBytes = len,
                    ggufVersion = parsedHeader.version,
                    tensorCount = parsedHeader.tensorCount,
                    contextLength = parsedHeader.contextLength,
                    detectedArchitecture = parsedHeader.architecture ?: base.architecture
                )
                else -> base.copy(
                    status = ModelRuntimeStatus.READY_STANDBY,
                    provisionedBytes = len,
                    ggufVersion = parsedHeader.version,
                    tensorCount = parsedHeader.tensorCount,
                    contextLength = parsedHeader.contextLength,
                    detectedArchitecture = parsedHeader.architecture ?: base.architecture
                )
            }
        } else {
            when (probe) {
                is ModelAssetProbe.Available -> base.copy(status = ModelRuntimeStatus.READY_STANDBY)
                is ModelAssetProbe.Pending -> base.copy(
                    status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED,
                    lastError = probe.detail
                )
                is ModelAssetProbe.Unavailable -> base.copy(
                    status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED,
                    lastError = "GGUF model unavailable (${probe.reason}). Degraded Local Knowledge Mode active."
                )
            }
        }
    }

    /**
     * Checks specifically whether the standalone APK asset exists at [AtlasModelManifest.assetPath].
     */
    fun assetExists(): Boolean {
        return ApkAssetModelSource(context).probeNow(manifest) is ModelAssetProbe.Available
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
        val minRam = manifest.minRamMb

        return if (availRamMb < minRam) {
            Pair(false, "Low RAM: ${availRamMb} MB available (Recommended: >= ${minRam} MB).")
        } else {
            Pair(true, "Compatible: ${availRamMb} MB RAM free (Recommended: ${minRam} MB).")
        }
    }

    fun checkStorageAvailability(): Pair<Boolean, String> {
        val modelSize = manifest.fileSizeBytes
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeBytes = stat.availableBlocksLong * stat.blockSizeLong
        val requiredBytes = modelSize + manifest.storageMarginBytes

        val freeMb = freeBytes / (1024 * 1024)
        val requiredMb = requiredBytes / (1024 * 1024)

        return if (freeBytes < requiredBytes) {
            Pair(false, "Insufficient internal storage: ${freeMb} MB free < ${requiredMb} MB required.")
        } else {
            Pair(true, "Storage OK: ${freeMb} MB free (Required: ${requiredMb} MB including ${manifest.storageMarginBytes / (1024 * 1024)} MB safety margin).")
        }
    }

    /**
     * Ensures the canonical GGUF model asset is available in `filesDir/models/`, unpacked atomically
     * from the active [ModelAssetSource] (APK asset or Play Asset Delivery install-time pack), synced to disk,
     * and verified via exact size, GGUF v3 header inspection, and SHA-256 before being exposed to [LocalGgufRuntime].
     * Strictly offline and protected against concurrent provisioning races.
     */
    suspend fun ensureModelProvisioned(verifyHash: Boolean = true): File? = withContext(Dispatchers.IO) {
        provisioningMutex.withLock {
            ensureModelProvisionedLocked(verifyHash)
        }
    }

    private suspend fun ensureModelProvisionedLocked(verifyHash: Boolean): File? {
        if (emergencyStopChecker()) {
            if (runtime.isModelLoaded) {
                runtime.unloadModel()
            }
            _builtInModelState.update {
                it.copy(
                    status = ModelRuntimeStatus.ERROR,
                    lastError = "Blocked by ATLAS Emergency Stop: model provisioning halted."
                )
            }
            return null
        }

        cleanupLeftoverTempFiles()

        val targetFile = getBuiltInModelFile()
        val initialProbe = probeAssetSuspend()

        if (targetFile.exists()) {
            val len = targetFile.length()
            val header = inspectGgufHeader(targetFile)
            val headerFailure = validateParsedHeader(header)
            val sizeValid = len == manifest.fileSizeBytes

            if (headerFailure != null || !sizeValid) {
                val corruptMsg = headerFailure
                    ?: "Corrupt or truncated GGUF file detected ($len / ${manifest.fileSizeBytes} bytes)."
                verifiedStamp = null
                targetFile.delete()
                if (initialProbe is ModelAssetProbe.Available) {
                    Log.w(TAG, "$corruptMsg Deleted invalid copy before atomic re-provisioning from ${initialProbe.sourceLabel}.")
                } else {
                    _builtInModelState.update {
                        it.copy(
                            status = ModelRuntimeStatus.ERROR,
                            provisionedBytes = 0L,
                            actualSha256 = null,
                            isChecksumVerified = false,
                            ggufVersion = header.version,
                            tensorCount = header.tensorCount,
                            contextLength = header.contextLength,
                            detectedArchitecture = header.architecture,
                            lastError = corruptMsg
                        )
                    }
                    return null
                }
            } else {
                val cached = verifiedStamp
                val cacheValid = cached != null &&
                    cached.byteLength == len &&
                    cached.lastModifiedMs == targetFile.lastModified() &&
                    cached.sha256.equals(manifest.sha256, ignoreCase = true)

                val hash = if (verifyHash || !cacheValid) {
                    calculateSha256(targetFile)
                } else {
                    cached!!.sha256
                }
                val verified = hash.equals(manifest.sha256, ignoreCase = true)

                if (!verified) {
                    val mismatchMsg = "Built-in GGUF SHA-256 checksum mismatch (expected ${manifest.sha256.take(12)}..., got ${hash.take(12)}...)."
                    verifiedStamp = null
                    targetFile.delete()
                    if (initialProbe is ModelAssetProbe.Available) {
                        Log.w(TAG, "$mismatchMsg Deleted tampered/mismatched file before re-provisioning from ${initialProbe.sourceLabel}.")
                    } else {
                        _builtInModelState.update {
                            it.copy(
                                status = ModelRuntimeStatus.ERROR,
                                provisionedBytes = 0L,
                                actualSha256 = hash,
                                isChecksumVerified = false,
                                ggufVersion = header.version,
                                tensorCount = header.tensorCount,
                                contextLength = header.contextLength,
                                detectedArchitecture = header.architecture,
                                lastError = mismatchMsg
                            )
                        }
                        return null
                    }
                } else {
                    verifiedStamp = VerifiedFileStamp(
                        byteLength = len,
                        lastModifiedMs = targetFile.lastModified(),
                        sha256 = hash
                    )
                    _builtInModelState.update {
                        it.copy(
                            deliveryMethod = (initialProbe as? ModelAssetProbe.Available)?.deliveryMethod ?: it.deliveryMethod,
                            sourceDetail = (initialProbe as? ModelAssetProbe.Available)?.detail ?: it.sourceDetail,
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
                    return targetFile
                }
            }
        }

        val availableProbe = initialProbe as? ModelAssetProbe.Available
        if (availableProbe == null) {
            val unavailableReason = when (initialProbe) {
                is ModelAssetProbe.Pending -> initialProbe.detail
                is ModelAssetProbe.Unavailable -> initialProbe.reason
                is ModelAssetProbe.Available -> ""
            }
            _builtInModelState.update {
                it.copy(
                    deliveryMethod = null,
                    sourceDetail = unavailableReason,
                    status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED,
                    provisionedBytes = 0L,
                    isChecksumVerified = null,
                    lastError = "Built-in GGUF weights unavailable ($unavailableReason); Degraded Local Knowledge Mode active."
                )
            }
            return null
        }

        val (storageOk, storageMsg) = checkStorageAvailability()
        if (!storageOk) {
            _builtInModelState.update {
                it.copy(
                    deliveryMethod = availableProbe.deliveryMethod,
                    sourceDetail = availableProbe.detail,
                    status = ModelRuntimeStatus.ERROR,
                    lastError = storageMsg
                )
            }
            return null
        }

        _builtInModelState.update {
            it.copy(
                deliveryMethod = availableProbe.deliveryMethod,
                sourceDetail = availableProbe.detail,
                status = ModelRuntimeStatus.PROVISIONING,
                lastError = null
            )
        }

        val partFile = getTempPartFile()
        val backupFile = getBackupSwapFile()

        return try {
            if (partFile.exists()) partFile.delete()
            if (backupFile.exists()) backupFile.delete()

            assetSource.openAssetStream(manifest).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                    output.fd.sync()
                }
            }

            if (emergencyStopChecker()) {
                partFile.delete()
                _builtInModelState.update {
                    it.copy(
                        status = ModelRuntimeStatus.ERROR,
                        provisionedBytes = 0L,
                        isChecksumVerified = false,
                        lastError = "Blocked by ATLAS Emergency Stop: discarded extracted model before promotion."
                    )
                }
                return null
            }

            // Validate extracted .part payload strictly BEFORE atomic promotion to targetFile
            val partLen = partFile.length()
            val header = inspectGgufHeader(partFile)
            val headerFailure = validateParsedHeader(header)
            val hash = calculateSha256(partFile)
            val hashMatches = hash.equals(manifest.sha256, ignoreCase = true)
            val sizeMatches = partLen == manifest.fileSizeBytes
            val validPart = sizeMatches && headerFailure == null && hashMatches

            if (!validPart) {
                partFile.delete()
                verifiedStamp = null
                val failureReason = when {
                    !sizeMatches -> "Extracted GGUF size mismatch ($partLen != ${manifest.fileSizeBytes} bytes)"
                    headerFailure != null -> headerFailure
                    !hashMatches -> "Built-in GGUF SHA-256 verification failed"
                    else -> "Extracted GGUF validation failed"
                }
                _builtInModelState.update {
                    it.copy(
                        status = ModelRuntimeStatus.ERROR,
                        provisionedBytes = 0L,
                        actualSha256 = hash,
                        isChecksumVerified = false,
                        ggufVersion = header.version,
                        tensorCount = header.tensorCount,
                        contextLength = header.contextLength,
                        detectedArchitecture = header.architecture ?: it.architecture,
                        lastError = failureReason
                    )
                }
                Log.e(TAG, "Rejected unverified GGUF extraction ($failureReason); .part removed.")
                return null
            }

            // Atomic replacement using temporary backup if an older target somehow existed
            var movedOldToBackup = false
            if (targetFile.exists()) {
                if (targetFile.renameTo(backupFile)) {
                    movedOldToBackup = true
                } else if (!targetFile.delete()) {
                    throw IllegalStateException("Unable to clear existing target file ${targetFile.name} for atomic replacement.")
                }
            }

            if (!partFile.renameTo(targetFile)) {
                if (movedOldToBackup && backupFile.exists()) {
                    backupFile.renameTo(targetFile)
                }
                throw IllegalStateException("Failed atomic rename from ${partFile.name} to ${targetFile.name}.")
            }
            if (backupFile.exists()) backupFile.delete()

            verifiedStamp = VerifiedFileStamp(
                byteLength = targetFile.length(),
                lastModifiedMs = targetFile.lastModified(),
                sha256 = hash
            )

            _builtInModelState.update {
                it.copy(
                    deliveryMethod = availableProbe.deliveryMethod,
                    sourceDetail = availableProbe.detail,
                    status = ModelRuntimeStatus.READY_STANDBY,
                    provisionedBytes = targetFile.length(),
                    actualSha256 = hash,
                    isChecksumVerified = true,
                    ggufVersion = header.version,
                    tensorCount = header.tensorCount,
                    contextLength = header.contextLength,
                    detectedArchitecture = header.architecture ?: it.architecture,
                    lastError = null
                )
            }
            Log.i(
                TAG,
                "Provisioned verified GGUF via ${availableProbe.deliveryMethod.name}. Size=${targetFile.length()}, SHA256=$hash"
            )
            targetFile
        } catch (e: Exception) {
            partFile.delete()
            verifiedStamp = null
            val err = e.localizedMessage ?: "Failed to unpack built-in GGUF weights"
            Log.e(TAG, "Asset provisioning error: $err", e)
            _builtInModelState.update {
                it.copy(
                    status = ModelRuntimeStatus.ERROR,
                    provisionedBytes = if (targetFile.exists()) targetFile.length() else 0L,
                    isChecksumVerified = false,
                    lastError = err
                )
            }
            null
        } finally {
            if (partFile.exists()) partFile.delete()
            if (backupFile.exists()) backupFile.delete()
        }
    }

    suspend fun loadBuiltInModel(preferredContextSize: Int = LocalGgufRuntime.DEFAULT_CONTEXT_SIZE): ModelLoadResult =
        withContext(Dispatchers.IO) {
            if (emergencyStopChecker()) {
                if (runtime.isModelLoaded) {
                    runtime.unloadModel()
                }
                val blockedMsg = "Blocked by ATLAS Emergency Stop: local GGUF load refused."
                _builtInModelState.update {
                    it.copy(status = ModelRuntimeStatus.ERROR, lastError = blockedMsg)
                }
                return@withContext ModelLoadResult(
                    success = false,
                    modelName = manifest.displayName,
                    loadTimeMs = 0L,
                    memoryUsedMb = 0L,
                    errorMessage = blockedMsg
                )
            }

            val file = ensureModelProvisioned(verifyHash = true)
            if (file == null || !file.exists()) {
                val msg = _builtInModelState.value.lastError ?: "Built-in model weights unavailable."
                return@withContext ModelLoadResult(
                    success = false,
                    modelName = manifest.displayName,
                    loadTimeMs = 0L,
                    memoryUsedMb = 0L,
                    errorMessage = msg
                )
            }

            if (emergencyStopChecker()) {
                if (runtime.isModelLoaded) {
                    runtime.unloadModel()
                }
                val blockedMsg = "Blocked by ATLAS Emergency Stop before runtime activation."
                _builtInModelState.update {
                    it.copy(status = ModelRuntimeStatus.ERROR, lastError = blockedMsg)
                }
                return@withContext ModelLoadResult(
                    success = false,
                    modelName = manifest.displayName,
                    loadTimeMs = 0L,
                    memoryUsedMb = 0L,
                    errorMessage = blockedMsg
                )
            }

            val (compatOk, compatMsg) = checkHardwareCompatibility()
            if (!runtime.isNativeAbiSupported()) {
                _builtInModelState.update {
                    it.copy(status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED, lastError = compatMsg)
                }
                return@withContext ModelLoadResult(
                    success = false,
                    modelName = manifest.displayName,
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
        verifiedStamp = null
        cleanupLeftoverTempFiles()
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

    private fun validateParsedHeader(header: GgufParsedHeader): String? {
        if (!header.isValid) {
            return "Invalid GGUF file header (missing GGUF magic or unreadable header)."
        }
        val ver = header.version
        if (ver != manifest.ggufVersion) {
            return "Unsupported GGUF version ($ver != expected v${manifest.ggufVersion})."
        }
        val tensors = header.tensorCount ?: 0L
        if (tensors <= 0L) {
            return "Invalid GGUF file: tensor count must be > 0 (found $tensors)."
        }
        val arch = header.architecture
        if (arch != null && !arch.equals(manifest.architecture, ignoreCase = true)) {
            return "Incompatible GGUF architecture '$arch' (expected '${manifest.architecture}')."
        }
        return null
    }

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
