package com.example.ai.runtime

import com.example.BuildConfig

/**
 * Canonical verified model identity backed directly by BuildConfig constants
 * generated from config/atlas-model-manifest.json at build time.
 */
data class AtlasModelManifest(
    val manifestVersion: Int = BuildConfig.ATLAS_MANIFEST_VERSION,
    val modelId: String = BuildConfig.ATLAS_MODEL_ID,
    val modelVersion: String = BuildConfig.ATLAS_MODEL_VERSION,
    val name: String = BuildConfig.ATLAS_MODEL_NAME,
    val displayName: String = BuildConfig.ATLAS_MODEL_DISPLAY_NAME,
    val family: String = BuildConfig.ATLAS_MODEL_FAMILY,
    val parameterCount: String = BuildConfig.ATLAS_MODEL_PARAMETER_COUNT,
    val filename: String = BuildConfig.ATLAS_MODEL_FILENAME,
    val originalFilename: String = BuildConfig.ATLAS_MODEL_ORIGINAL_FILENAME,
    val assetPath: String = BuildConfig.ATLAS_MODEL_ASSET_PATH,
    val sourceRepository: String = BuildConfig.ATLAS_MODEL_REPO,
    val upstreamBaseRepository: String = BuildConfig.ATLAS_MODEL_UPSTREAM_REPO,
    val immutableCommit: String = BuildConfig.ATLAS_MODEL_COMMIT,
    val pinnedUrl: String = BuildConfig.ATLAS_MODEL_PINNED_URL,
    val fileSizeBytes: Long = BuildConfig.ATLAS_MODEL_SIZE_BYTES,
    val sha256: String = BuildConfig.ATLAS_MODEL_SHA256,
    val ggufVersion: Int = BuildConfig.ATLAS_MODEL_GGUF_VERSION,
    val architecture: String = BuildConfig.ATLAS_MODEL_ARCHITECTURE,
    val quantization: String = BuildConfig.ATLAS_MODEL_QUANTIZATION,
    val contextLength: Long = BuildConfig.ATLAS_MODEL_CONTEXT_LENGTH,
    val chatTemplate: String = BuildConfig.ATLAS_MODEL_CHAT_TEMPLATE,
    val license: String = BuildConfig.ATLAS_MODEL_LICENSE,
    val minRamMb: Long = BuildConfig.ATLAS_MODEL_MIN_RAM_MB,
    val storageMarginBytes: Long = BuildConfig.ATLAS_MODEL_STORAGE_MARGIN_BYTES,
    val playAssetPackName: String = BuildConfig.ATLAS_PAD_PACK_NAME,
    val playAssetPackDeliveryType: String = BuildConfig.ATLAS_PAD_DELIVERY_TYPE
) {
    companion object {
        val canonical: AtlasModelManifest = AtlasModelManifest()
    }
}
