package com.example.ai.runtime

import android.content.Context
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
import java.io.InputStream
import java.util.concurrent.TimeUnit

enum class ModelDeliveryMethod(val label: String) {
    APK_ASSET("APK Bundled Asset"),
    PLAY_ASSET_DELIVERY("Play Asset Delivery (install-time)")
}

sealed class ModelAssetProbe {
    abstract val deliveryMethod: ModelDeliveryMethod

    data class Available(
        override val deliveryMethod: ModelDeliveryMethod,
        val sourceLabel: String,
        val detail: String,
        val knownByteSize: Long? = null
    ) : ModelAssetProbe()

    data class Pending(
        override val deliveryMethod: ModelDeliveryMethod,
        val statusCode: Int,
        val detail: String
    ) : ModelAssetProbe()

    data class Unavailable(
        override val deliveryMethod: ModelDeliveryMethod,
        val reason: String
    ) : ModelAssetProbe()
}

data class HybridSourceResolution(
    val selectedSource: ModelAssetSource?,
    val selectedProbe: ModelAssetProbe.Available?,
    val probes: List<ModelAssetProbe>,
    val summaryReason: String
)

/**
 * Shared local asset abstraction unifying standalone APK bundled assets and
 * Play Asset Delivery install-time packs with zero direct HTTP/network fetching.
 */
interface ModelAssetSource {
    val deliveryMethod: ModelDeliveryMethod
    val sourceLabel: String

    fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe

    suspend fun probe(manifest: AtlasModelManifest): ModelAssetProbe = withContext(Dispatchers.IO) {
        probeNow(manifest)
    }

    @Throws(Exception::class)
    suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream
}

class ApkAssetModelSource(
    private val context: Context
) : ModelAssetSource {
    override val deliveryMethod: ModelDeliveryMethod = ModelDeliveryMethod.APK_ASSET
    override val sourceLabel: String = "APK Asset (${deliveryMethod.label})"

    override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
        val assetPath = manifest.assetPath.trimStart('/')
        if (assetPath.isBlank()) {
            return ModelAssetProbe.Unavailable(deliveryMethod, "Canonical asset path is empty.")
        }
        return try {
            val dir = assetPath.substringBeforeLast("/", "")
            val fileName = assetPath.substringAfterLast("/")
            val listed = context.assets.list(dir)?.contains(fileName) == true
            if (listed) {
                val fdSize = runCatching {
                    context.assets.openFd(assetPath).use { it.length }
                }.getOrNull()?.takeIf { it > 0L }
                ModelAssetProbe.Available(
                    deliveryMethod = deliveryMethod,
                    sourceLabel = sourceLabel,
                    detail = "Bundled APK asset ready at assets/$assetPath",
                    knownByteSize = fdSize
                )
            } else {
                ModelAssetProbe.Unavailable(
                    deliveryMethod = deliveryMethod,
                    reason = "Bundled APK asset missing at assets/$assetPath."
                )
            }
        } catch (t: Throwable) {
            ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Unable to inspect APK asset assets/$assetPath: ${t.localizedMessage ?: t.javaClass.simpleName}"
            )
        }
    }

    override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream = withContext(Dispatchers.IO) {
        context.assets.open(manifest.assetPath.trimStart('/'))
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
    private val appContext = context.applicationContext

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

    override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
        return resolveLocalPackOnly(manifest)
            ?: ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Play Asset Delivery pack '${manifest.playAssetPackName}' is not installed."
            )
    }

    override suspend fun probe(manifest: AtlasModelManifest): ModelAssetProbe = withContext(Dispatchers.IO) {
        resolveLocalPackOnly(manifest)?.let { return@withContext it }

        val statusInfo = runCatching {
            gateway.queryPackStatus(manifest.playAssetPackName)
        }.getOrNull()

        if (statusInfo == null) {
            return@withContext ModelAssetProbe.Unavailable(
                deliveryMethod = deliveryMethod,
                reason = "Play Asset Delivery pack '${manifest.playAssetPackName}' is unavailable on this installation."
            )
        }

        when (statusInfo.statusCode) {
            AssetPackStatus.COMPLETED -> {
                resolveLocalPackOnly(manifest) ?: ModelAssetProbe.Unavailable(
                    deliveryMethod = deliveryMethod,
                    reason = "PAD pack '${manifest.playAssetPackName}' reported COMPLETED but expected asset '${manifest.assetPath}' was missing."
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
            knownByteSize = file.length()
        )
    }

    private fun resolvePackAssetFile(manifest: AtlasModelManifest): File? {
        val location = runCatching { gateway.getPackLocation(manifest.playAssetPackName) }.getOrNull()
            ?: return null
        return try {
            val baseDir = File(location.assetsPath).canonicalFile
            val candidate = File(baseDir, manifest.assetPath.trimStart('/')).canonicalFile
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

    fun resolveNow(manifest: AtlasModelManifest): HybridSourceResolution {
        val probes = mutableListOf<ModelAssetProbe>()
        var chosenSource: ModelAssetSource? = null
        var chosenProbe: ModelAssetProbe.Available? = null
        for (source in sources) {
            val p = source.probeNow(manifest)
            probes.add(p)
            if (chosenSource == null && p is ModelAssetProbe.Available) {
                chosenSource = source
                chosenProbe = p
            }
        }
        return buildResolution(chosenSource, chosenProbe, probes)
    }

    suspend fun resolve(manifest: AtlasModelManifest): HybridSourceResolution {
        val probes = mutableListOf<ModelAssetProbe>()
        var chosenSource: ModelAssetSource? = null
        var chosenProbe: ModelAssetProbe.Available? = null
        for (source in sources) {
            val p = source.probe(manifest)
            probes.add(p)
            if (chosenSource == null && p is ModelAssetProbe.Available) {
                chosenSource = source
                chosenProbe = p
            }
        }
        return buildResolution(chosenSource, chosenProbe, probes)
    }

    private fun buildResolution(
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

        return HybridSourceResolution(
            selectedSource = chosenSource,
            selectedProbe = chosenProbe,
            probes = probes,
            summaryReason = summary
        )
    }

    override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
        val resolution = resolveNow(manifest)
        return resolution.selectedProbe ?: resolution.probes.firstOrNull { it is ModelAssetProbe.Pending }
            ?: ModelAssetProbe.Unavailable(deliveryMethod, resolution.summaryReason)
    }

    override suspend fun probe(manifest: AtlasModelManifest): ModelAssetProbe {
        val resolution = resolve(manifest)
        return resolution.selectedProbe ?: resolution.probes.firstOrNull { it is ModelAssetProbe.Pending }
            ?: ModelAssetProbe.Unavailable(deliveryMethod, resolution.summaryReason)
    }

    override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream {
        val resolution = resolve(manifest)
        val source = resolution.selectedSource
            ?: throw FileNotFoundException(resolution.summaryReason)
        return source.openAssetStream(manifest)
    }

    companion object {
        fun createDefault(context: Context): HybridModelAssetSource {
            val appContext = context.applicationContext
            return HybridModelAssetSource(
                sources = listOf(
                    ApkAssetModelSource(appContext),
                    PlayAssetDeliveryModelSource(appContext)
                )
            )
        }
    }
}
