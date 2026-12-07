package com.example.ai.runtime

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.assetpacks.AssetPackManager
import com.google.android.play.core.assetpacks.AssetPackManagerFactory
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal fun normalizeAssetPath(rawPath: String): String {
    var normalized = rawPath.trim().replace('\\', '/').trimStart('/')
    while (normalized.startsWith("assets/")) {
        normalized = normalized.removePrefix("assets/").trimStart('/')
    }
    return normalized
}

enum class ModelDeliveryMethod(val label: String) {
    APK_ASSET("APK Bundled Asset"),
    PLAY_ASSET_DELIVERY("Play Asset Delivery (install-time)")
}

enum class ModelDiagnosticCategory(val label: String) {
    MODEL_NOT_PACKAGED("Model Not Packaged"),
    MODEL_PACKAGED_INACCESSIBLE("Model Packaged / Inaccessible"),
    MODEL_DETECTED_ZIP_FALLBACK("Packaged (Recovered via APK ZIP)"),
    MODEL_DETECTED_PENDING_EXTRACT("Detected • Pending Extract"),
    EXTRACTION_IN_PROGRESS("Extracting Weights"),
    VERIFICATION_IN_PROGRESS("Verifying GGUF & SHA-256"),
    CHECKSUM_MISMATCH("Integrity / Checksum Mismatch"),
    INSUFFICIENT_STORAGE("Insufficient Storage"),
    RUNTIME_LOAD_FAILURE("Runtime Loading Failure"),
    READY_STANDBY_DISK("Verified on Disk • Standby"),
    NEURAL_ACTIVE("Genuine Neural Inference Active"),
    PAD_PENDING("Play Asset Delivery Pending")
}

sealed class ModelAssetProbe {
    abstract val deliveryMethod: ModelDeliveryMethod

    data class Available(
        override val deliveryMethod: ModelDeliveryMethod,
        val sourceLabel: String,
        val detail: String,
        val knownByteSize: Long? = null,
        val diagnosticCategory: ModelDiagnosticCategory = ModelDiagnosticCategory.MODEL_DETECTED_PENDING_EXTRACT,
        val resolvedViaZipFallback: Boolean = false,
        val traceDetail: String = detail
    ) : ModelAssetProbe()

    data class Pending(
        override val deliveryMethod: ModelDeliveryMethod,
        val statusCode: Int,
        val detail: String
    ) : ModelAssetProbe()

    data class Unavailable(
        override val deliveryMethod: ModelDeliveryMethod,
        val reason: String,
        val isInaccessibleError: Boolean = false,
        val traceDetail: String = reason
    ) : ModelAssetProbe()
}

data class HybridSourceResolution(
    val selectedSource: ModelAssetSource?,
    val selectedProbe: ModelAssetProbe.Available?,
    val probes: List<ModelAssetProbe>,
    val summaryReason: String,
    val diagnosticCategory: ModelDiagnosticCategory,
    val activeSourceImpl: String,
    val probedAssetPath: String,
    val traceSummary: String
)

/**
 * Shared local asset abstraction unifying standalone APK bundled assets and
 * Play Asset Delivery install-time packs with zero direct HTTP/network fetching.
 */
interface ModelAssetSource {
    val deliveryMethod: ModelDeliveryMethod
    val sourceLabel: String
    val implementationName: String
        get() = this::class.java.simpleName.ifBlank { "ModelAssetSource" }

    fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe

    suspend fun probe(manifest: AtlasModelManifest): ModelAssetProbe = withContext(Dispatchers.IO) {
        probeNow(manifest)
    }

    @Throws(Exception::class)
    suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream
}

class ApkAssetModelSource(
    context: Context,
    private val apkPathsProvider: () -> List<String> = { collectInstalledApkPaths(context) }
) : ModelAssetSource {
    private val appContext: Context = context.applicationContext ?: context
    override val deliveryMethod: ModelDeliveryMethod = ModelDeliveryMethod.APK_ASSET
    override val sourceLabel: String = "APK Asset (${deliveryMethod.label})"
    override val implementationName: String = "ApkAssetModelSource"

    private data class ZipProbeResult(
        val entrySize: Long? = null,
        val compressionMethod: Int? = null,
        val apkName: String? = null,
        val inspectedApkCount: Int = 0,
        val inaccessibleReason: String? = null
    )

    override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
        val assetPath = normalizeAssetPath(manifest.assetPath)
        if (assetPath.isBlank()) {
            return ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Canonical asset path is empty.",
                isInaccessibleError = true,
                traceDetail = "manifest.assetPath normalized to blank string"
            )
        }
        val expectedEntry = "assets/$assetPath"
        var openFdDetail: String
        var openFdAccessError: String? = null

        // Strategy 1: Direct AssetFileDescriptor probe (standard for ZIP_STORED uncompressed .gguf)
        try {
            val fdLength = appContext.assets.openFd(assetPath).use { afd -> afd.length }
            if (fdLength > 0L) {
                return ModelAssetProbe.Available(
                    deliveryMethod = deliveryMethod,
                    sourceLabel = sourceLabel,
                    detail = "Bundled APK asset ready at $expectedEntry",
                    knownByteSize = fdLength,
                    diagnosticCategory = ModelDiagnosticCategory.MODEL_DETECTED_PENDING_EXTRACT,
                    resolvedViaZipFallback = false,
                    traceDetail = "openFd($assetPath)=${fdLength}B"
                )
            }
            openFdDetail = if (fdLength == AssetFileDescriptor.UNKNOWN_LENGTH) {
                "openFd=UNKNOWN_LENGTH"
            } else {
                "openFd=EMPTY($fdLength)"
            }
        } catch (t: Throwable) {
            val desc = "${t.javaClass.simpleName}: ${t.message ?: "no detail"}"
            openFdDetail = "openFd->$desc"
            if (t !is FileNotFoundException) {
                openFdAccessError = desc
            }
        }

        // Strategy 2: Direct AssetManager streaming header probe (never reads the full 258 MB payload into RAM)
        var openStreamDetail: String
        var openStreamAccessError: String? = null
        try {
            val bytesRead = appContext.assets.open(assetPath).use { stream ->
                val sample = ByteArray(24)
                stream.read(sample)
            }
            if (bytesRead > 0) {
                val zipInfo = inspectApkZipForEntry(assetPath)
                return ModelAssetProbe.Available(
                    deliveryMethod = deliveryMethod,
                    sourceLabel = sourceLabel,
                    detail = "Bundled APK asset ready at $expectedEntry",
                    knownByteSize = zipInfo.entrySize,
                    diagnosticCategory = ModelDiagnosticCategory.MODEL_DETECTED_PENDING_EXTRACT,
                    resolvedViaZipFallback = false,
                    traceDetail = "$openFdDetail; open($assetPath)=${bytesRead}B sample"
                )
            }
            openStreamDetail = "open=EOF($bytesRead)"
        } catch (t: Throwable) {
            val desc = "${t.javaClass.simpleName}: ${t.message ?: "no detail"}"
            openStreamDetail = "open->$desc"
            if (t !is FileNotFoundException) {
                openStreamAccessError = desc
            }
        }

        // Strategy 3: Direct installed APK & split APK ZIP entry lookup fallback
        val zipResult = inspectApkZipForEntry(assetPath)
        if (zipResult.entrySize != null && zipResult.entrySize > 0L) {
            val methodName = when (zipResult.compressionMethod) {
                ZipEntry.STORED -> "STORED"
                ZipEntry.DEFLATED -> "DEFLATED"
                else -> "METHOD_${zipResult.compressionMethod}"
            }
            val trace = "$openFdDetail; $openStreamDetail; ZipFile(${zipResult.apkName})=$expectedEntry (${zipResult.entrySize}B, $methodName)"
            Log.i(TAG, "Recovered GGUF asset via APK ZIP fallback: $trace")
            return ModelAssetProbe.Available(
                deliveryMethod = deliveryMethod,
                sourceLabel = sourceLabel,
                detail = "Bundled APK ZIP asset ready at $expectedEntry (${zipResult.apkName ?: "base.apk"})",
                knownByteSize = zipResult.entrySize,
                diagnosticCategory = ModelDiagnosticCategory.MODEL_DETECTED_ZIP_FALLBACK,
                resolvedViaZipFallback = true,
                traceDetail = trace
            )
        }

        val combinedAccessError = listOfNotNull(
            zipResult.inaccessibleReason,
            openStreamAccessError,
            openFdAccessError
        ).firstOrNull()

        val zipTrace = when {
            zipResult.inaccessibleReason != null -> "ZipFile error: ${zipResult.inaccessibleReason}"
            zipResult.inspectedApkCount == 0 -> "No readable installed APK paths returned"
            else -> "Inspected ${zipResult.inspectedApkCount} APK(s); $expectedEntry not in ZIP"
        }
        val fullTrace = "$openFdDetail | $openStreamDetail | $zipTrace"

        return if (combinedAccessError != null || zipResult.inspectedApkCount == 0) {
            ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Bundled APK asset inaccessible at $expectedEntry (${combinedAccessError ?: zipTrace}).",
                isInaccessibleError = true,
                traceDetail = fullTrace
            )
        } else {
            ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Bundled APK asset missing at $expectedEntry ($zipTrace).",
                isInaccessibleError = false,
                traceDetail = fullTrace
            )
        }
    }

    override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream = withContext(Dispatchers.IO) {
        val assetPath = normalizeAssetPath(manifest.assetPath)
        if (assetPath.isBlank()) {
            throw FileNotFoundException("Canonical asset path is empty.")
        }

        val assetStreamError: Throwable? = try {
            return@withContext appContext.assets.open(assetPath)
        } catch (t: Throwable) {
            t
        }

        val (zipStream, zipError) = openZipAssetStreamWithError(assetPath)
        if (zipStream != null) {
            return@withContext zipStream
        }

        val amReason = assetStreamError?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "unknown"
        val zipReason = zipError ?: "no matching entry in installed APKs"
        throw FileNotFoundException(
            "Unable to open bundled APK asset at assets/$assetPath [AssetManager: $amReason | ApkZip: $zipReason]"
        )
    }

    private fun inspectApkZipForEntry(assetPath: String): ZipProbeResult {
        val zipEntryName = "assets/$assetPath"
        val apkPaths = apkPathsProvider()
        var inspectedCount = 0
        var lastAccessError: String? = null

        for (apkPath in apkPaths) {
            val file = File(apkPath)
            if (!file.exists()) {
                lastAccessError = lastAccessError ?: "APK path does not exist: ${file.name}"
                continue
            }
            if (!file.isFile || !file.canRead()) {
                lastAccessError = lastAccessError ?: "APK unreadable: ${file.name}"
                continue
            }
            try {
                ZipFile(file).use { zip ->
                    inspectedCount++
                    val entry = zip.getEntry(zipEntryName)
                    if (entry != null) {
                        if (entry.size > 0L) {
                            return ZipProbeResult(
                                entrySize = entry.size,
                                compressionMethod = entry.method,
                                apkName = file.name,
                                inspectedApkCount = inspectedCount,
                                inaccessibleReason = null
                            )
                        } else {
                            lastAccessError = "ZIP entry $zipEntryName in ${file.name} has invalid size=${entry.size}"
                        }
                    }
                }
            } catch (t: Throwable) {
                lastAccessError = "${file.name}: ${t.javaClass.simpleName}: ${t.message}"
                Log.w(TAG, "Failed inspecting APK archive ${file.absolutePath}: ${t.message}")
            }
        }
        return ZipProbeResult(
            entrySize = null,
            compressionMethod = null,
            apkName = null,
            inspectedApkCount = inspectedCount,
            inaccessibleReason = lastAccessError
        )
    }

    private fun openZipAssetStreamWithError(assetPath: String): Pair<InputStream?, String?> {
        val zipEntryName = "assets/$assetPath"
        var lastError: String? = null
        val apkPaths = apkPathsProvider()
        for (apkPath in apkPaths) {
            val file = File(apkPath)
            if (!file.exists() || !file.isFile || !file.canRead()) {
                lastError = lastError ?: "Unreadable APK path: $apkPath"
                continue
            }
            var zip: ZipFile? = null
            try {
                zip = ZipFile(file)
                val entry = zip.getEntry(zipEntryName)
                if (entry != null && entry.size > 0L) {
                    val rawStream = zip.getInputStream(entry)
                    val ownedZip = zip
                    val wrapped = object : FilterInputStream(rawStream) {
                        @Volatile
                        private var closed = false
                        override fun close() {
                            if (closed) return
                            closed = true
                            try {
                                super.close()
                            } finally {
                                runCatching { ownedZip.close() }
                            }
                        }
                    }
                    return wrapped to null
                }
                zip.close()
            } catch (t: Throwable) {
                lastError = "${file.name}: ${t.javaClass.simpleName}: ${t.message}"
                runCatching { zip?.close() }
            }
        }
        return null to lastError
    }

    companion object {
        private const val TAG = "ApkAssetModelSource"

        fun collectInstalledApkPaths(context: Context): List<String> {
            val appCtx = context.applicationContext ?: context
            val appInfo = runCatching { appCtx.applicationInfo }.getOrNull()
            val paths = linkedSetOf<String>()
            runCatching { appCtx.packageResourcePath }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { paths.add(it) }
            if (appInfo != null) {
                appInfo.sourceDir?.takeIf { it.isNotBlank() }?.let { paths.add(it) }
                appInfo.publicSourceDir?.takeIf { it.isNotBlank() }?.let { paths.add(it) }
                appInfo.splitSourceDirs?.forEach { splitPath ->
                    if (!splitPath.isNullOrBlank()) paths.add(splitPath)
                }
                appInfo.splitPublicSourceDirs?.forEach { splitPath ->
                    if (!splitPath.isNullOrBlank()) paths.add(splitPath)
                }
            }
            return paths.toList()
        }
    }
}

data class PlayAssetPackLocation(
    val assetsPath: String
)

data class PlayAssetPackStatusInfo(
    val statusCode: Int,
    val errorCode: Int = 0
)

interface PlayAssetPackGateway {
    fun getPackLocation(packName: String): PlayAssetPackLocation?
    fun queryPackStatus(packName: String): PlayAssetPackStatusInfo?
}

class PlayCoreAssetPackGateway(
    context: Context
) : PlayAssetPackGateway {
    private val appContext = context.applicationContext ?: context

    @Volatile
    private var managerCache: AssetPackManager? = null

    private fun getManagerOrNull(): AssetPackManager? {
        managerCache?.let { return it }
        return try {
            AssetPackManagerFactory.getInstance(appContext).also { managerCache = it }
        } catch (t: Throwable) {
            Log.d(TAG, "AssetPackManager unavailable: ${t.message}")
            null
        }
    }

    override fun getPackLocation(packName: String): PlayAssetPackLocation? {
        return try {
            val loc = getManagerOrNull()?.getPackLocation(packName) ?: return null
            val assetsPath = loc.assetsPath() ?: return null
            if (assetsPath.isBlank()) null else PlayAssetPackLocation(assetsPath)
        } catch (t: Throwable) {
            Log.d(TAG, "getPackLocation failed for $packName: ${t.message}")
            null
        }
    }

    override fun queryPackStatus(packName: String): PlayAssetPackStatusInfo? {
        return try {
            val manager = getManagerOrNull() ?: return null
            val states = Tasks.await(
                manager.getPackStates(listOf(packName)),
                STATUS_QUERY_TIMEOUT_MS,
                TimeUnit.MILLISECONDS
            )
            val state = states.packStates()[packName] ?: return null
            PlayAssetPackStatusInfo(
                statusCode = state.status(),
                errorCode = state.errorCode()
            )
        } catch (t: Throwable) {
            Log.d(TAG, "queryPackStatus unavailable for $packName: ${t.message}")
            null
        }
    }

    companion object {
        private const val TAG = "PlayAssetPackGateway"
        private const val STATUS_QUERY_TIMEOUT_MS = 250L
    }
}

class PlayAssetDeliveryModelSource(
    private val gateway: PlayAssetPackGateway
) : ModelAssetSource {

    constructor(context: Context) : this(PlayCoreAssetPackGateway(context))

    override val deliveryMethod: ModelDeliveryMethod = ModelDeliveryMethod.PLAY_ASSET_DELIVERY
    override val sourceLabel: String = "Play Asset Delivery (${deliveryMethod.label})"
    override val implementationName: String = "PlayAssetDeliveryModelSource"

    override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
        return resolveLocalPackOnly(manifest)
            ?: ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Play Asset Delivery pack '${manifest.playAssetPackName}' is not installed."
            )
    }

    override suspend fun probe(manifest: AtlasModelManifest): ModelAssetProbe = withContext(Dispatchers.IO) {
        resolveLocalPackOnly(manifest)?.let { return@withContext it }

        val statusResult = runCatching {
            gateway.queryPackStatus(manifest.playAssetPackName)
        }
        if (statusResult.isFailure) {
            val err = statusResult.exceptionOrNull()
            return@withContext ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Play Asset Delivery pack '${manifest.playAssetPackName}' is not installed.",
                isInaccessibleError = false,
                traceDetail = "PAD gateway unavailable: ${err?.javaClass?.simpleName}: ${err?.message}"
            )
        }

        val statusInfo = statusResult.getOrNull()
            ?: return@withContext ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Play Asset Delivery pack '${manifest.playAssetPackName}' is unavailable on this installation."
            )

        when (statusInfo.statusCode) {
            AssetPackStatus.COMPLETED -> {
                resolveLocalPackOnly(manifest) ?: ModelAssetProbe.Unavailable(
                    deliveryMethod = deliveryMethod,
                    reason = "PAD pack '${manifest.playAssetPackName}' reported COMPLETED but expected asset '${manifest.assetPath}' was missing.",
                    isInaccessibleError = true
                )
            }
            AssetPackStatus.PENDING,
            AssetPackStatus.DOWNLOADING,
            AssetPackStatus.TRANSFERRING,
            AssetPackStatus.WAITING_FOR_WIFI,
            AssetPackStatus.REQUIRES_USER_CONFIRMATION -> {
                ModelAssetProbe.Pending(
                    deliveryMethod = deliveryMethod,
                    statusCode = statusInfo.statusCode,
                    detail = "PAD pack '${manifest.playAssetPackName}' is ${statusName(statusInfo.statusCode)} (err=${statusInfo.errorCode})."
                )
            }
            AssetPackStatus.FAILED,
            AssetPackStatus.CANCELED,
            AssetPackStatus.NOT_INSTALLED,
            AssetPackStatus.UNKNOWN -> {
                ModelAssetProbe.Unavailable(
                    deliveryMethod = deliveryMethod,
                    reason = "PAD pack '${manifest.playAssetPackName}' state is ${statusName(statusInfo.statusCode)} (err=${statusInfo.errorCode})."
                )
            }
            else -> {
                ModelAssetProbe.Unavailable(
                    deliveryMethod = deliveryMethod,
                    reason = "PAD pack '${manifest.playAssetPackName}' returned unrecognized state ${statusInfo.statusCode}."
                )
            }
        }
    }

    override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream = withContext(Dispatchers.IO) {
        val assetFile = resolvePackAssetFile(manifest)
            ?: throw FileNotFoundException(
                "Play Asset Delivery asset '${manifest.assetPath}' unavailable in pack '${manifest.playAssetPackName}'."
            )
        FileInputStream(assetFile)
    }

    private fun resolveLocalPackOnly(manifest: AtlasModelManifest): ModelAssetProbe.Available? {
        val file = resolvePackAssetFile(manifest) ?: return null
        return ModelAssetProbe.Available(
            deliveryMethod = deliveryMethod,
            sourceLabel = sourceLabel,
            detail = "PAD pack '${manifest.playAssetPackName}' ready at ${file.name}",
            knownByteSize = file.length(),
            diagnosticCategory = ModelDiagnosticCategory.MODEL_DETECTED_PENDING_EXTRACT,
            traceDetail = "PAD path=${file.absolutePath} (${file.length()}B)"
        )
    }

    private fun resolvePackAssetFile(manifest: AtlasModelManifest): File? {
        val location = runCatching { gateway.getPackLocation(manifest.playAssetPackName) }.getOrNull()
            ?: return null
        return try {
            val baseDir = File(location.assetsPath).canonicalFile
            val normalized = normalizeAssetPath(manifest.assetPath)
            val candidate = File(baseDir, normalized).canonicalFile
            val basePath = baseDir.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
            if (!candidate.path.startsWith(basePath)) {
                Log.w(TAG, "Blocked path traversal outside PAD assets dir: ${candidate.path}")
                return null
            }
            if (candidate.exists() && candidate.isFile && candidate.canRead() && candidate.length() > 0L) {
                candidate
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Failed resolving PAD file: ${t.message}")
            null
        }
    }

    companion object {
        private const val TAG = "PlayAssetDeliverySource"

        fun statusName(status: Int): String = when (status) {
            AssetPackStatus.PENDING -> "PENDING"
            AssetPackStatus.DOWNLOADING -> "DOWNLOADING"
            AssetPackStatus.TRANSFERRING -> "TRANSFERRING"
            AssetPackStatus.COMPLETED -> "COMPLETED"
            AssetPackStatus.FAILED -> "FAILED"
            AssetPackStatus.CANCELED -> "CANCELED"
            AssetPackStatus.WAITING_FOR_WIFI -> "WAITING_FOR_WIFI"
            AssetPackStatus.REQUIRES_USER_CONFIRMATION -> "REQUIRES_USER_CONFIRMATION"
            AssetPackStatus.NOT_INSTALLED -> "NOT_INSTALLED"
            AssetPackStatus.UNKNOWN -> "UNKNOWN"
            else -> "STATUS_$status"
        }
    }
}

class HybridModelAssetSource(
    private val sources: List<ModelAssetSource>
) : ModelAssetSource {

    override val deliveryMethod: ModelDeliveryMethod
        get() = sources.firstOrNull()?.deliveryMethod ?: ModelDeliveryMethod.APK_ASSET

    override val sourceLabel: String = "Hybrid Local Asset Source"
    override val implementationName: String =
        "HybridModelAssetSource(${sources.joinToString(" -> ") { it.implementationName }})"

    fun resolveNow(manifest: AtlasModelManifest): HybridSourceResolution {
        val probes = mutableListOf<ModelAssetProbe>()
        var chosenSource: ModelAssetSource? = null
        var chosenProbe: ModelAssetProbe.Available? = null
        for (source in sources) {
            val p = try {
                source.probeNow(manifest)
            } catch (t: Throwable) {
                ModelAssetProbe.Unavailable(
                    deliveryMethod = source.deliveryMethod,
                    reason = "${source.implementationName} failed: ${t.javaClass.simpleName}: ${t.message}",
                    isInaccessibleError = true
                )
            }
            probes.add(p)
            if (p is ModelAssetProbe.Available) {
                chosenSource = source
                chosenProbe = p
                break
            }
        }
        return buildResolution(manifest, chosenSource, chosenProbe, probes)
    }

    suspend fun resolve(manifest: AtlasModelManifest): HybridSourceResolution {
        val probes = mutableListOf<ModelAssetProbe>()
        var chosenSource: ModelAssetSource? = null
        var chosenProbe: ModelAssetProbe.Available? = null
        for (source in sources) {
            val p = try {
                source.probe(manifest)
            } catch (t: Throwable) {
                ModelAssetProbe.Unavailable(
                    deliveryMethod = source.deliveryMethod,
                    reason = "${source.implementationName} failed: ${t.javaClass.simpleName}: ${t.message}",
                    isInaccessibleError = true
                )
            }
            probes.add(p)
            if (p is ModelAssetProbe.Available) {
                chosenSource = source
                chosenProbe = p
                break
            }
        }
        return buildResolution(manifest, chosenSource, chosenProbe, probes)
    }

    private fun buildResolution(
        manifest: AtlasModelManifest,
        chosenSource: ModelAssetSource?,
        chosenProbe: ModelAssetProbe.Available?,
        probes: List<ModelAssetProbe>
    ): HybridSourceResolution {
        val summary = chosenProbe?.detail ?: probes.joinToString(" | ") { probe ->
            when (probe) {
                is ModelAssetProbe.Available -> probe.detail
                is ModelAssetProbe.Pending -> probe.detail
                is ModelAssetProbe.Unavailable -> probe.reason
            }
        }.ifBlank { "No local model asset source configured." }

        val category = when {
            chosenProbe != null -> chosenProbe.diagnosticCategory
            probes.any { it is ModelAssetProbe.Pending } -> ModelDiagnosticCategory.PAD_PENDING
            probes.any { it is ModelAssetProbe.Unavailable && it.isInaccessibleError } ->
                ModelDiagnosticCategory.MODEL_PACKAGED_INACCESSIBLE
            else -> ModelDiagnosticCategory.MODEL_NOT_PACKAGED
        }

        val trace = probes.joinToString(" | ") { probe ->
            when (probe) {
                is ModelAssetProbe.Available -> probe.traceDetail
                is ModelAssetProbe.Pending -> probe.detail
                is ModelAssetProbe.Unavailable -> probe.traceDetail
            }
        }

        val normalized = normalizeAssetPath(manifest.assetPath)
        val activeImpl = chosenSource?.let { "$implementationName -> ${it.implementationName}" }
            ?: implementationName

        return HybridSourceResolution(
            selectedSource = chosenSource,
            selectedProbe = chosenProbe,
            probes = probes,
            summaryReason = summary,
            diagnosticCategory = category,
            activeSourceImpl = activeImpl,
            probedAssetPath = if (normalized.isBlank()) manifest.assetPath else "assets/$normalized",
            traceSummary = trace
        )
    }

    override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
        val resolution = resolveNow(manifest)
        return resolution.selectedProbe ?: resolution.probes.firstOrNull { it is ModelAssetProbe.Pending }
            ?: ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = resolution.summaryReason,
                isInaccessibleError = resolution.diagnosticCategory == ModelDiagnosticCategory.MODEL_PACKAGED_INACCESSIBLE,
                traceDetail = resolution.traceSummary
            )
    }

    override suspend fun probe(manifest: AtlasModelManifest): ModelAssetProbe {
        val resolution = resolve(manifest)
        return resolution.selectedProbe ?: resolution.probes.firstOrNull { it is ModelAssetProbe.Pending }
            ?: ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = resolution.summaryReason,
                isInaccessibleError = resolution.diagnosticCategory == ModelDiagnosticCategory.MODEL_PACKAGED_INACCESSIBLE,
                traceDetail = resolution.traceSummary
            )
    }

    override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream {
        val resolution = resolve(manifest)
        val source = resolution.selectedSource
            ?: throw FileNotFoundException(resolution.summaryReason)
        return source.openAssetStream(manifest)
    }

    companion object {
        fun createDefault(context: Context): HybridModelAssetSource {
            val appContext = context.applicationContext ?: context
            return HybridModelAssetSource(
                sources = listOf(
                    ApkAssetModelSource(appContext),
                    PlayAssetDeliveryModelSource(appContext)
                )
            )
        }
    }
}
