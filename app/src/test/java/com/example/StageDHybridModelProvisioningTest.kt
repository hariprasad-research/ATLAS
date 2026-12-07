package com.example

import android.content.Context
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ChatMessage
import com.example.ai.CoreAiReadiness
import com.example.ai.GenerationRequest
import com.example.ai.MouseEngine
import com.example.ai.providers.LocalInferenceProvider
import com.example.ai.runtime.ApkAssetModelSource
import com.example.ai.runtime.AtlasModelManifest
import com.example.ai.runtime.HybridModelAssetSource
import com.example.ai.runtime.LocalGgufRuntime
import com.example.ai.runtime.LocalModelManager
import com.example.ai.runtime.ManagedModel
import com.example.ai.runtime.ModelAssetProbe
import com.example.ai.runtime.ModelAssetSource
import com.example.ai.runtime.ModelDeliveryMethod
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.ai.runtime.PlayAssetDeliveryModelSource
import com.example.ai.runtime.PlayAssetPackGateway
import com.example.ai.runtime.PlayAssetPackLocation
import com.example.ai.runtime.PlayAssetPackStatusInfo
import com.example.data.local.AppDatabase
import com.example.data.local.entities.ConversationEntity
import com.example.security.AutonomyController
import com.example.security.CoreGovernanceController
import com.example.security.InternetMode
import com.example.security.KeystoreManager
import com.example.security.NetworkAuditTracker
import com.example.security.PermissionGate
import com.example.security.RequestSource
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.ai.runtime.ModelDiagnosticCategory
import com.example.ai.runtime.normalizeAssetPath
import com.example.ui.MouseUiState
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MouseTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StageDHybridModelProvisioningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetSingletons()
        NetworkAuditTracker.clear()
        PermissionGate.getInstance(context).setInternetMode(InternetMode.OFFLINE_ONLY)
        LocalGgufRuntime.getInstance().unloadModel()
        cleanModelDir()
        ShadowStatFs.registerStats(Environment.getDataDirectory(), 4096, 200_000, 200_000)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        LocalGgufRuntime.getInstance().unloadModel()
        cleanModelDir()
        db.close()
        resetSingletons()
        NetworkAuditTracker.clear()
        ShadowStatFs.reset()
    }

    private fun cleanModelDir() {
        File(context.filesDir, "models").deleteRecursively()
    }

    private fun resetSingletons() {
        val gateField = PermissionGate::class.java.getDeclaredField("INSTANCE")
        gateField.isAccessible = true
        gateField.set(null, null)

        val autoField = AutonomyController::class.java.getDeclaredField("INSTANCE")
        autoField.isAccessible = true
        autoField.set(null, null)
    }

    private fun buildSyntheticGgufBytes(
        totalBytes: Int = 4096,
        magic: String = "GGUF",
        version: Int = 3,
        tensorCount: Long = 4L,
        kvCount: Long = 0L
    ): ByteArray {
        val out = ByteArray(totalBytes)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(magic.toByteArray(Charsets.US_ASCII).copyOf(4))
        if (totalBytes >= 24) {
            buf.putInt(version)
            buf.putLong(tensorCount)
            buf.putLong(kvCount)
        }
        for (i in 24 until totalBytes) {
            out[i] = ((i * 31 + 7) and 0xFF).toByte()
        }
        return out
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun testManifestFor(bytes: ByteArray): AtlasModelManifest {
        return AtlasModelManifest.canonical.copy(
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256Hex(bytes)
        )
    }

    private class FakeModelAssetSource(
        override val deliveryMethod: ModelDeliveryMethod,
        private val bytesProvider: () -> ByteArray,
        private val available: Boolean = true,
        private val streamFactory: ((AtlasModelManifest) -> InputStream)? = null
    ) : ModelAssetSource {
        val openCount = AtomicInteger(0)
        override val sourceLabel: String = "Fake ${deliveryMethod.label}"

        override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
            return if (available) {
                val payload = bytesProvider()
                ModelAssetProbe.Available(
                    deliveryMethod = deliveryMethod,
                    sourceLabel = sourceLabel,
                    detail = "Test asset ready via ${deliveryMethod.name}",
                    knownByteSize = payload.size.toLong()
                )
            } else {
                ModelAssetProbe.Unavailable(deliveryMethod, "Test source absent")
            }
        }

        override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream {
            openCount.incrementAndGet()
            return streamFactory?.invoke(manifest) ?: ByteArrayInputStream(bytesProvider())
        }
    }

    @Test
    fun `canonical manifest matches verified Stage C-D SmolLM2 360M Q4_K_M identity`() {
        val canonical = AtlasModelManifest.canonical
        assertEquals("smollm2_360m", canonical.modelId)
        assertEquals("ATLAS Core SmolLM2 360M", canonical.displayName)
        assertEquals("smollm2_360m.gguf", canonical.filename)
        assertEquals("SmolLM2-360M-Instruct-Q4_K_M.gguf", canonical.originalFilename)
        assertEquals("models/smollm2_360m.gguf", canonical.assetPath)
        assertEquals(270_590_880L, canonical.fileSizeBytes)
        assertEquals("2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2", canonical.sha256)
        assertEquals(3, canonical.ggufVersion)
        assertEquals("llama", canonical.architecture)
        assertEquals("Q4_K_M", canonical.quantization)
        assertEquals(8192L, canonical.contextLength)
        assertEquals("ChatML compatible", canonical.chatTemplate)
        assertEquals("Apache-2.0", canonical.license)
        assertEquals("bartowski/SmolLM2-360M-Instruct-GGUF", canonical.sourceRepository)
        assertEquals("HuggingFaceTB/SmolLM2-360M-Instruct", canonical.upstreamBaseRepository)
        assertEquals("7be6f65f1db715fe5dc5a4634c0d459b4eed42ec", canonical.immutableCommit)
        assertEquals("smollm2_model", canonical.playAssetPackName)
        assertEquals("install-time", canonical.playAssetPackDeliveryType)
        assertEquals(64L * 1024 * 1024, canonical.storageMarginBytes)

        val defaultManaged = ManagedModel()
        assertEquals(canonical.fileSizeBytes, defaultManaged.fileSizeBytes)
        assertEquals(canonical.sha256, defaultManaged.expectedSha256)
        assertEquals(canonical.modelId, ManagedModel.BUILTIN_MODEL_ID)
    }

    @Test
    fun `1_valid APK asset extracts atomically to filesDir models directory`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { payload })

        val manager = LocalModelManager(
            context = context,
            manifest = manifest,
            assetSource = apkFake
        )
        val extracted = manager.ensureModelProvisioned(verifyHash = true)

        assertNotNull(extracted)
        assertEquals(File(context.filesDir, "models/smollm2_360m.gguf").absolutePath, extracted!!.absolutePath)
        assertTrue(extracted.exists())
        assertEquals(payload.size.toLong(), extracted.length())
        assertFalse(manager.getTempPartFile().exists())

        val state = manager.builtInModelState.value
        assertEquals(ModelRuntimeStatus.READY_STANDBY, state.status)
        assertEquals(ModelDeliveryMethod.APK_ASSET, state.deliveryMethod)
        assertEquals(true, state.isChecksumVerified)
        assertEquals(3, state.ggufVersion)
        assertEquals(4L, state.tensorCount)
    }

    @Test
    fun `2_correct SHA-256 verification succeeds and records lowercase hex digest`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 8192)
        val manifest = testManifestFor(payload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { payload })

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = apkFake)
        val file = manager.ensureModelProvisioned(verifyHash = true)

        assertNotNull(file)
        assertEquals(manifest.sha256, manager.builtInModelState.value.actualSha256)
        assertEquals(true, manager.builtInModelState.value.isChecksumVerified)
    }

    @Test
    fun `3_incorrect SHA-256 rejects payload, cleans temp files, and blocks LocalGgufRuntime`() = runBlocking {
        val goodPayload = buildSyntheticGgufBytes(totalBytes = 4096)
        val tamperedPayload = goodPayload.copyOf().apply { this[128] = (this[128].toInt() xor 0x55).toByte() }
        val manifest = testManifestFor(goodPayload)
        val badHashSource = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { tamperedPayload })

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = badHashSource)
        val provisioned = manager.ensureModelProvisioned(verifyHash = true)

        assertNull(provisioned)
        assertFalse(manager.getBuiltInModelFile().exists())
        assertFalse(manager.getTempPartFile().exists())
        assertEquals(ModelRuntimeStatus.ERROR, manager.builtInModelState.value.status)
        assertEquals(false, manager.builtInModelState.value.isChecksumVerified)
        assertTrue(manager.builtInModelState.value.lastError.orEmpty().contains("SHA-256", ignoreCase = true))

        val loadRes = manager.loadBuiltInModel()
        assertFalse(loadRes.success)
        assertFalse(manager.runtime.isModelLoaded)
    }

    @Test
    fun `4_incorrect file size rejects payload before atomic promotion`() = runBlocking {
        val expectedPayload = buildSyntheticGgufBytes(totalBytes = 4096)
        val wrongSizePayload = buildSyntheticGgufBytes(totalBytes = 2048)
        val manifest = testManifestFor(expectedPayload)
        val source = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { wrongSizePayload })

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = source)
        val provisioned = manager.ensureModelProvisioned(verifyHash = true)

        assertNull(provisioned)
        assertFalse(manager.getBuiltInModelFile().exists())
        assertFalse(manager.getTempPartFile().exists())
        assertEquals(ModelRuntimeStatus.ERROR, manager.builtInModelState.value.status)
        assertTrue(manager.builtInModelState.value.lastError.orEmpty().contains("size", ignoreCase = true))
    }

    @Test
    fun `5_invalid GGUF header magic, version, and zero tensorCount are rejected`() = runBlocking {
        // Case A: Bad magic even if size and sha256 match
        val badMagic = buildSyntheticGgufBytes(totalBytes = 4096, magic = "FAKE")
        val badMagicManager = LocalModelManager(
            context = context,
            manifest = testManifestFor(badMagic),
            assetSource = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { badMagic })
        )
        assertNull(badMagicManager.ensureModelProvisioned(verifyHash = true))
        assertEquals(ModelRuntimeStatus.ERROR, badMagicManager.builtInModelState.value.status)
        assertFalse(badMagicManager.getBuiltInModelFile().exists())

        // Case B: Unsupported GGUF version (v2 instead of v3)
        val wrongVersion = buildSyntheticGgufBytes(totalBytes = 4096, version = 2)
        val wrongVersionManager = LocalModelManager(
            context = context,
            manifest = testManifestFor(wrongVersion),
            assetSource = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { wrongVersion })
        )
        assertNull(wrongVersionManager.ensureModelProvisioned(verifyHash = true))
        assertEquals(ModelRuntimeStatus.ERROR, wrongVersionManager.builtInModelState.value.status)

        // Case C: Zero tensor count
        val zeroTensor = buildSyntheticGgufBytes(totalBytes = 4096, version = 3, tensorCount = 0L)
        val zeroTensorManager = LocalModelManager(
            context = context,
            manifest = testManifestFor(zeroTensor),
            assetSource = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { zeroTensor })
        )
        assertNull(zeroTensorManager.ensureModelProvisioned(verifyHash = true))
        assertEquals(ModelRuntimeStatus.ERROR, zeroTensorManager.builtInModelState.value.status)
        assertTrue(zeroTensorManager.builtInModelState.value.lastError.orEmpty().contains("tensor count", ignoreCase = true))
    }

    @Test
    fun `6_missing asset enters UNAVAILABLE_DEGRADED without crashing`() = runBlocking {
        val absentManifest = AtlasModelManifest.canonical.copy(
            assetPath = "models/missing_unbundled_test.gguf",
            playAssetPackName = "missing_pad_pack"
        )
        val manager = LocalModelManager(context = context, manifest = absentManifest)
        assertFalse(manager.assetExists())
        assertFalse(manager.hasLoadableModelSource())

        val provisioned = manager.ensureModelProvisioned(verifyHash = true)
        assertNull(provisioned)
        assertEquals(ModelRuntimeStatus.UNAVAILABLE_DEGRADED, manager.builtInModelState.value.status)
        assertNull(manager.builtInModelState.value.deliveryMethod)

        val loadRes = manager.loadBuiltInModel()
        assertFalse(loadRes.success)
        assertFalse(manager.runtime.isModelLoaded)
    }

    @Test
    fun `7_insufficient storage fails cleanly before extracting model`() = runBlocking {
        // 1000 blocks * 4096 = ~4 MB free < 64+ MB required
        ShadowStatFs.registerStats(Environment.getDataDirectory(), 4096, 1000, 1000)

        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { payload })

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = apkFake)
        val (storageOk, storageMsg) = manager.checkStorageAvailability()
        assertFalse(storageOk)
        assertTrue(storageMsg.contains("Insufficient internal storage"))

        val result = manager.ensureModelProvisioned(verifyHash = true)
        assertNull(result)
        assertEquals(0, apkFake.openCount.get())
        assertEquals(ModelRuntimeStatus.ERROR, manager.builtInModelState.value.status)
    }

    @Test
    fun `8_existing verified model is reused without redundant extraction`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { payload })

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = apkFake)
        val first = manager.ensureModelProvisioned(verifyHash = true)
        val second = manager.ensureModelProvisioned(verifyHash = true)
        val third = manager.ensureModelProvisioned(verifyHash = false)

        assertNotNull(first)
        assertEquals(first!!.absolutePath, second?.absolutePath)
        assertEquals(first.absolutePath, third?.absolutePath)
        assertEquals("Verified model on disk must only be extracted once", 1, apkFake.openCount.get())
        assertEquals(true, manager.builtInModelState.value.isChecksumVerified)
        assertEquals(ModelRuntimeStatus.READY_STANDBY, manager.builtInModelState.value.status)
    }

    @Test
    fun `9_interrupted part extraction cleans leftover partial artifacts cleanly`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)

        // Leftover .part on startup is purged automatically
        val partFile = File(context.filesDir, "models/${manifest.modelId}.gguf.part")
        partFile.parentFile?.mkdirs()
        partFile.writeText("STALE_INTERRUPTED_PART")

        val failingStreamSource = FakeModelAssetSource(
            deliveryMethod = ModelDeliveryMethod.APK_ASSET,
            bytesProvider = { payload },
            streamFactory = {
                object : InputStream() {
                    private var count = 0
                    override fun read(): Int {
                        if (count++ >= 128) throw IOException("Simulated stream interruption")
                        return payload[count - 1].toInt() and 0xFF
                    }
                }
            }
        )

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = failingStreamSource)
        assertFalse("Leftover .part must be cleaned on initialization", partFile.exists())

        val res = manager.ensureModelProvisioned(verifyHash = true)
        assertNull(res)
        assertFalse("Interrupted .part must be deleted after IOException", manager.getTempPartFile().exists())
        assertFalse("Target file must not exist after interrupted extraction", manager.getBuiltInModelFile().exists())
        assertEquals(ModelRuntimeStatus.ERROR, manager.builtInModelState.value.status)
    }

    @Test
    fun `10_atomic replacement cleans corrupt disk copy and replaces only after verification`() = runBlocking {
        val validPayload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(validPayload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { validPayload })

        // Write corrupt/stale bytes matching neither header nor hash at target location
        val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
        val targetFile = File(modelsDir, manifest.filename)
        targetFile.writeBytes(buildSyntheticGgufBytes(totalBytes = 4096).apply { this[100] = 0x7F })

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = apkFake)
        val replaced = manager.ensureModelProvisioned(verifyHash = true)

        assertNotNull(replaced)
        assertEquals(1, apkFake.openCount.get())
        assertFalse(manager.getTempPartFile().exists())
        assertEquals(manifest.sha256, sha256Hex(replaced!!.readBytes()))
        assertEquals(ModelRuntimeStatus.READY_STANDBY, manager.builtInModelState.value.status)
    }

    @Test
    fun `11_concurrent provisioning calls serialize via mutex and extract only once`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)
        val slowApkSource = FakeModelAssetSource(
            deliveryMethod = ModelDeliveryMethod.APK_ASSET,
            bytesProvider = { payload },
            streamFactory = {
                Thread.sleep(60)
                ByteArrayInputStream(payload)
            }
        )

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = slowApkSource)
        val results = (1..6).map {
            async(Dispatchers.IO) {
                manager.ensureModelProvisioned(verifyHash = true)
            }
        }.awaitAll()

        assertTrue(results.all { it != null && it.exists() })
        assertEquals(
            "Concurrent provisioning requests must extract asset stream exactly once",
            1,
            slowApkSource.openCount.get()
        )
        assertFalse(manager.getTempPartFile().exists())
    }

    @Test
    fun `12_emergency stop blocks provisioning, model loading, and chat engine execution`() = runBlocking {
        val gate = PermissionGate.getInstance(context)
        val keystore = KeystoreManager(context)
        val autonomy = AutonomyController.getInstance(context)
        val governance = CoreGovernanceController(db, keystore, gate, autonomy)
        governance.initialize()

        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { payload })
        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = apkFake)

        governance.engageEmergencyStop("Stage D safety check", RequestSource.OWNER_UI)
        assertTrue(gate.isEmergencyStopped())

        val provisioned = manager.ensureModelProvisioned(verifyHash = true)
        assertNull("Provisioning must fail closed under Emergency Stop", provisioned)
        assertEquals(0, apkFake.openCount.get())
        assertFalse(manager.getBuiltInModelFile().exists())

        val loadRes = manager.loadBuiltInModel()
        assertFalse("loadBuiltInModel must fail closed under Emergency Stop", loadRes.success)
        assertTrue(loadRes.errorMessage.orEmpty().contains("Emergency Stop", ignoreCase = true))
        assertFalse(manager.runtime.isModelLoaded)

        val engine = MouseEngine(context, db, gate, keystore)
        db.conversationDao().insertConversation(ConversationEntity(id = "staged-conv", title = "Safety"))
        val blockedMsg = engine.processUserMessage("staged-conv", "Load and respond")
        assertEquals("ATLAS Emergency Stop Guard", blockedMsg.providerUsed)

        assertTrue(governance.releaseEmergencyStop(RequestSource.OWNER_UI))
    }

    @Test
    fun `13_PAD asset source handles unavailable, pending, failed, and installed pack states cleanly`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)

        // State 1: NOT_INSTALLED -> UNAVAILABLE_DEGRADED
        val notInstalledSource = PlayAssetDeliveryModelSource(object : PlayAssetPackGateway {
            override fun getPackLocation(packName: String): PlayAssetPackLocation? = null
            override fun queryPackStatus(packName: String): PlayAssetPackStatusInfo =
                PlayAssetPackStatusInfo(AssetPackStatus.NOT_INSTALLED)
        })
        assertTrue(notInstalledSource.probe(manifest) is ModelAssetProbe.Unavailable)

        // State 2: PENDING / DOWNLOADING -> Pending without triggering download UI
        val pendingSource = PlayAssetDeliveryModelSource(object : PlayAssetPackGateway {
            override fun getPackLocation(packName: String): PlayAssetPackLocation? = null
            override fun queryPackStatus(packName: String): PlayAssetPackStatusInfo =
                PlayAssetPackStatusInfo(AssetPackStatus.DOWNLOADING)
        })
        val pendingProbe = pendingSource.probe(manifest)
        assertTrue(pendingProbe is ModelAssetProbe.Pending)
        assertEquals(AssetPackStatus.DOWNLOADING, (pendingProbe as ModelAssetProbe.Pending).statusCode)

        // State 3: Gateway exception (no Play Store) -> safe Unavailable
        val noPlayStoreSource = PlayAssetDeliveryModelSource(object : PlayAssetPackGateway {
            override fun getPackLocation(packName: String): PlayAssetPackLocation? {
                throw IllegalStateException("Play Services not present")
            }
            override fun queryPackStatus(packName: String): PlayAssetPackStatusInfo? {
                throw IllegalStateException("Play Services not present")
            }
        })
        assertTrue(noPlayStoreSource.probe(manifest) is ModelAssetProbe.Unavailable)

        // State 4: Default PAD fallback inside HybridModelAssetSource when APK asset is absent
        val padOnlyManifest = manifest.copy(assetPath = "models/pad_only_test.gguf")
        val hybridUnavailable = HybridModelAssetSource(
            listOf(ApkAssetModelSource(context), notInstalledSource)
        )
        val unavailableManager = LocalModelManager(
            context = context,
            manifest = padOnlyManifest,
            assetSource = hybridUnavailable
        )
        assertNull(unavailableManager.ensureModelProvisioned())
        assertEquals(ModelRuntimeStatus.UNAVAILABLE_DEGRADED, unavailableManager.builtInModelState.value.status)

        // State 5: Installed PAD pack directory -> provisions & verifies cleanly when APK asset is absent
        val padAssetsRoot = tempFolder.newFolder("pad_assets")
        val padModelFile = File(padAssetsRoot, padOnlyManifest.assetPath).apply {
            parentFile?.mkdirs()
            writeBytes(payload)
        }
        assertTrue(padModelFile.exists())

        val installedPadSource = PlayAssetDeliveryModelSource(object : PlayAssetPackGateway {
            override fun getPackLocation(packName: String): PlayAssetPackLocation? =
                if (packName == padOnlyManifest.playAssetPackName) PlayAssetPackLocation(padAssetsRoot.absolutePath) else null

            override fun queryPackStatus(packName: String): PlayAssetPackStatusInfo =
                PlayAssetPackStatusInfo(AssetPackStatus.COMPLETED)
        })
        val hybridPad = HybridModelAssetSource(listOf(ApkAssetModelSource(context), installedPadSource))
        val padManager = LocalModelManager(context = context, manifest = padOnlyManifest, assetSource = hybridPad)

        val provisioned = padManager.ensureModelProvisioned(verifyHash = true)
        assertNotNull(provisioned)
        assertEquals(ModelDeliveryMethod.PLAY_ASSET_DELIVERY, padManager.builtInModelState.value.deliveryMethod)
        assertEquals(true, padManager.builtInModelState.value.isChecksumVerified)
        assertEquals(ModelRuntimeStatus.READY_STANDBY, padManager.builtInModelState.value.status)
    }

    @Test
    fun `14_offline provisioning and inference operate with zero network audit events`() = runBlocking {
        PermissionGate.getInstance(context).setInternetMode(InternetMode.OFFLINE_ONLY)
        val auditStart = System.currentTimeMillis()

        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { payload })

        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = apkFake)
        val provisioned = manager.ensureModelProvisioned(verifyHash = true)
        assertNotNull(provisioned)
        assertEquals(0, NetworkAuditTracker.getEventsSince(auditStart).size)
        provisioned!!.delete()

        // When weights are absent, LocalInferenceProvider runs offline Degraded Mode cleanly
        val absentManager = LocalModelManager(
            context = context,
            manifest = AtlasModelManifest.canonical.copy(
                assetPath = "models/missing_unbundled_test.gguf",
                playAssetPackName = "missing_pad_pack"
            )
        )
        val provider = LocalInferenceProvider(
            context = context,
            memoryDao = db.memoryDao(),
            knowledgeDao = db.knowledgeDao(),
            researchDao = db.researchDao(),
            modelManager = absentManager
        )
        val avail = provider.checkAvailability()
        assertEquals(CoreAiReadiness.DEGRADED_KNOWLEDGE_ONLY, avail.readiness)
        val result = provider.generate(GenerationRequest(messages = listOf(ChatMessage("user", "Status check"))))
        assertFalse(result.isOnline)
        assertFalse(result.isGenuineNeuralInference)
        assertEquals(0, NetworkAuditTracker.getEventsSince(auditStart).size)
    }

    @Test
    fun `15_apk asset source resolves uncompressed ZIP_STORED entry even when AssetManager list does not expose nested file`() = runBlocking {
        assertEquals("models/smollm2_360m.gguf", normalizeAssetPath("assets/models/smollm2_360m.gguf"))
        assertEquals("models/smollm2_360m.gguf", normalizeAssetPath("/models/smollm2_360m.gguf"))

        val payload = buildSyntheticGgufBytes(totalBytes = 8192)
        val manifest = testManifestFor(payload).copy(
            assetPath = "models/zip_fallback_test.gguf",
            playAssetPackName = "missing_pad_pack"
        )
        val fakeApk = tempFolder.newFile("ATLAS-synthetic-standalone.apk")

        // Create a real ZIP archive containing uncompressed ZIP_STORED assets/models/smollm2_360m.gguf
        ZipOutputStream(FileOutputStream(fakeApk)).use { zos ->
            val entry = ZipEntry("assets/${manifest.assetPath}").apply {
                method = ZipEntry.STORED
                size = payload.size.toLong()
                compressedSize = payload.size.toLong()
                crc = CRC32().apply { update(payload) }.value
            }
            zos.putNextEntry(entry)
            zos.write(payload)
            zos.closeEntry()
        }

        // Robolectric's context.assets does NOT contain the synthetic asset; ApkAssetModelSource must still find & extract it from the APK ZIP
        val apkSource = ApkAssetModelSource(context) { listOf(fakeApk.absolutePath) }
        val probe = apkSource.probeNow(manifest)
        assertTrue("Expected Available probe from APK package fallback, got $probe", probe is ModelAssetProbe.Available)
        assertEquals(payload.size.toLong(), (probe as ModelAssetProbe.Available).knownByteSize)

        val hybridSource = HybridModelAssetSource(
            listOf(
                apkSource,
                PlayAssetDeliveryModelSource(object : PlayAssetPackGateway {
                    override fun getPackLocation(packName: String): PlayAssetPackLocation? = null
                    override fun queryPackStatus(packName: String): PlayAssetPackStatusInfo =
                        PlayAssetPackStatusInfo(AssetPackStatus.NOT_INSTALLED)
                })
            )
        )
        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = hybridSource)
        val extracted = manager.ensureModelProvisioned(verifyHash = true)
        assertNotNull(extracted)
        assertEquals(payload.size.toLong(), extracted!!.length())
        assertEquals(ModelDeliveryMethod.APK_ASSET, manager.builtInModelState.value.deliveryMethod)
        assertEquals(true, manager.builtInModelState.value.isChecksumVerified)
        assertEquals(ModelRuntimeStatus.READY_STANDBY, manager.builtInModelState.value.status)
    }

    @Test
    fun `16_provisioning emits explicit PROVISIONING and VERIFYING transitions before READY_STANDBY`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload)
        val apkFake = FakeModelAssetSource(ModelDeliveryMethod.APK_ASSET, { payload })
        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = apkFake)

        val observedStatuses = Collections.synchronizedList(mutableListOf<ModelRuntimeStatus>())
        val collectJob = launch(Dispatchers.Unconfined) {
            manager.builtInModelState.collect { observedStatuses.add(it.status) }
        }
        try {
            val file = manager.ensureModelProvisioned(verifyHash = true)
            assertNotNull(file)
            assertTrue("Expected PROVISIONING in transition history: $observedStatuses", observedStatuses.contains(ModelRuntimeStatus.PROVISIONING))
            assertTrue("Expected VERIFYING in transition history: $observedStatuses", observedStatuses.contains(ModelRuntimeStatus.VERIFYING))
            assertEquals(ModelRuntimeStatus.READY_STANDBY, manager.builtInModelState.value.status)

            val provIdx = observedStatuses.indexOf(ModelRuntimeStatus.PROVISIONING)
            val verifyIdx = observedStatuses.indexOf(ModelRuntimeStatus.VERIFYING)
            assertTrue("PROVISIONING must precede VERIFYING", provIdx in 0 until verifyIdx)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `17_settings ui accurately reflects all seven Phase 4 ATLAS Core states and bundled pending state`() {
        var currentModel by mutableStateOf(
            ManagedModel(status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED, lastError = "Offline model weights missing")
        )

        composeRule.setContent {
            MouseTheme {
                SettingsScreen(
                    uiState = MouseUiState(builtInModel = currentModel),
                    onSelectInteractionMode = {},
                    onSetPreference = { _, _, _, _ -> },
                    onNavigate = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("UNAVAILABLE").assertIsDisplayed()

        // Bundled in APK before extraction shows Bundled rather than Unavailable
        currentModel = ManagedModel(
            status = ModelRuntimeStatus.READY_STANDBY,
            deliveryMethod = ModelDeliveryMethod.APK_ASSET,
            provisionedBytes = 0L
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("READY").assertIsDisplayed()
        composeRule.onNodeWithText("Bundled (258 MB GGUF • Pending Extract)").assertIsDisplayed()

        currentModel = ManagedModel(status = ModelRuntimeStatus.PROVISIONING)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("PROVISIONING").assertIsDisplayed()

        currentModel = ManagedModel(status = ModelRuntimeStatus.VERIFYING)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("VERIFYING").assertIsDisplayed()

        currentModel = ManagedModel(status = ModelRuntimeStatus.LOADING)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("LOADING").assertIsDisplayed()

        currentModel = ManagedModel(
            status = ModelRuntimeStatus.LOADED_ACTIVE,
            deliveryMethod = ModelDeliveryMethod.APK_ASSET,
            provisionedBytes = ManagedModel.BUILTIN_MODEL_SIZE_BYTES,
            ggufVersion = 3,
            tensorCount = 290L,
            isChecksumVerified = true
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("NEURAL ACTIVE").assertIsDisplayed()

        currentModel = ManagedModel(
            status = ModelRuntimeStatus.ERROR,
            diagnosticCategory = ModelDiagnosticCategory.CHECKSUM_MISMATCH,
            lastError = "Built-in GGUF SHA-256 verification failed"
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("ERROR").assertIsDisplayed()
        composeRule.onNodeWithText("Integrity / Checksum Mismatch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Built-in GGUF SHA-256 verification failed").performScrollTo().assertIsDisplayed()

        // Verify Build Identity, manifest version, probed asset path, active source, and Recheck button
        composeRule.onNodeWithText("assets/models/smollm2_360m.gguf", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v${currentModel.appVersionName} (vc${currentModel.appVersionCode})", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("recheck_core_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `18_split apk discovery streams GGUF cleanly without extraction during recheck`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 8192)
        val manifest = testManifestFor(payload).copy(
            assetPath = "models/split_apk_test.gguf",
            playAssetPackName = "missing_pad_pack"
        )
        val baseApk = tempFolder.newFile("base.apk")
        val splitApk = tempFolder.newFile("split_config.arm64_v8a.apk")

        // Base APK does NOT contain the model; split APK contains uncompressed ZIP_STORED entry
        ZipOutputStream(FileOutputStream(baseApk)).use { zos ->
            val dummy = "manifest".toByteArray()
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(dummy)
            zos.closeEntry()
        }
        ZipOutputStream(FileOutputStream(splitApk)).use { zos ->
            val entry = ZipEntry("assets/${manifest.assetPath}").apply {
                method = ZipEntry.STORED
                size = payload.size.toLong()
                compressedSize = payload.size.toLong()
                crc = CRC32().apply { update(payload) }.value
            }
            zos.putNextEntry(entry)
            zos.write(payload)
            zos.closeEntry()
        }

        val padCalledCount = AtomicInteger(0)
        val splitSource = ApkAssetModelSource(context) { listOf(baseApk.absolutePath, splitApk.absolutePath) }
        val spyPadSource = PlayAssetDeliveryModelSource(object : PlayAssetPackGateway {
            override fun getPackLocation(packName: String): PlayAssetPackLocation? {
                padCalledCount.incrementAndGet()
                return null
            }
            override fun queryPackStatus(packName: String): PlayAssetPackStatusInfo? {
                padCalledCount.incrementAndGet()
                return PlayAssetPackStatusInfo(AssetPackStatus.NOT_INSTALLED)
            }
        })

        val hybrid = HybridModelAssetSource(listOf(splitSource, spyPadSource))
        val manager = LocalModelManager(context = context, manifest = manifest, assetSource = hybrid)

        // Recheck availability MUST detect split APK model WITHOUT extracting to disk
        val checked = manager.recheckModelAvailability()
        assertEquals(ModelRuntimeStatus.READY_STANDBY, checked.status)
        assertEquals(ModelDeliveryMethod.APK_ASSET, checked.deliveryMethod)
        assertEquals(ModelDiagnosticCategory.MODEL_DETECTED_ZIP_FALLBACK, checked.diagnosticCategory)
        assertEquals("assets/${manifest.assetPath}", checked.probedAssetPath)
        assertEquals(0, padCalledCount.get())
        assertFalse("Recheck must NOT extract model weights", manager.getBuiltInModelFile().exists())

        // Now full extraction succeeds from split APK ZIP stream
        val extracted = manager.ensureModelProvisioned(verifyHash = true)
        assertNotNull(extracted)
        assertEquals(payload.size.toLong(), extracted!!.length())
        assertEquals(ModelRuntimeStatus.READY_STANDBY, manager.builtInModelState.value.status)
        assertEquals(ModelDiagnosticCategory.READY_STANDBY_DISK, manager.builtInModelState.value.diagnosticCategory)
        assertEquals(true, manager.builtInModelState.value.isChecksumVerified)
    }

    @Test
    fun `19_distinguishes missing package vs inaccessible asset archive in diagnostics`() = runBlocking {
        val payload = buildSyntheticGgufBytes(totalBytes = 4096)
        val manifest = testManifestFor(payload).copy(
            assetPath = "models/diagnostic_missing_test.gguf",
            playAssetPackName = "missing_pad_pack"
        )

        // Case A: Readable APK exists, asset genuinely not packaged -> MODEL_NOT_PACKAGED
        val emptyApk = tempFolder.newFile("empty-assets.apk")
        ZipOutputStream(FileOutputStream(emptyApk)).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write("ok".toByteArray())
            zos.closeEntry()
        }
        val missingSource = ApkAssetModelSource(context) { listOf(emptyApk.absolutePath) }
        val missingManager = LocalModelManager(
            context = context,
            manifest = manifest,
            assetSource = HybridModelAssetSource(listOf(missingSource))
        )
        val missingState = missingManager.recheckModelAvailability()
        assertEquals(ModelRuntimeStatus.UNAVAILABLE_DEGRADED, missingState.status)
        assertEquals(ModelDiagnosticCategory.MODEL_NOT_PACKAGED, missingState.diagnosticCategory)
        assertTrue(missingState.lastError.orEmpty().contains("not present", ignoreCase = true))

        // Case B: Corrupt/unreadable APK ZIP causes IOException -> MODEL_PACKAGED_INACCESSIBLE with trace preserved
        val corruptApk = tempFolder.newFile("corrupt-unreadable.apk").apply {
            writeText("NOT_A_VALID_ZIP_ARCHIVE")
        }
        val inaccessibleSource = ApkAssetModelSource(context) { listOf(corruptApk.absolutePath) }
        val inaccessibleManager = LocalModelManager(
            context = context,
            manifest = manifest,
            assetSource = HybridModelAssetSource(listOf(inaccessibleSource))
        )
        val inaccessibleState = inaccessibleManager.recheckModelAvailability()
        assertEquals(ModelRuntimeStatus.UNAVAILABLE_DEGRADED, inaccessibleState.status)
        assertEquals(ModelDiagnosticCategory.MODEL_PACKAGED_INACCESSIBLE, inaccessibleState.diagnosticCategory)
        assertTrue(
            "Expected inaccessible asset diagnostic message, got: ${inaccessibleState.lastError}",
            inaccessibleState.lastError.orEmpty().contains("could not be opened", ignoreCase = true)
        )
        assertTrue(
            "Expected ZipFile error preserved in discoveryDetail: ${inaccessibleState.discoveryDetail}",
            inaccessibleState.discoveryDetail.orEmpty().contains("ZipFile error", ignoreCase = true)
        )
    }

    @Test
    fun `20_settings recheck button triggers non-destructive diagnostic check without extraction`() {
        var recheckClicks = 0
        var verifyClicks = 0
        val sampleModel = ManagedModel(
            status = ModelRuntimeStatus.READY_STANDBY,
            deliveryMethod = ModelDeliveryMethod.APK_ASSET,
            diagnosticCategory = ModelDiagnosticCategory.MODEL_DETECTED_ZIP_FALLBACK,
            discoveryDetail = "openFd->FileNotFoundException | open->FileNotFoundException | ZipFile(base.apk)=assets/models/smollm2_360m.gguf"
        )

        composeRule.setContent {
            MouseTheme {
                SettingsScreen(
                    uiState = MouseUiState(builtInModel = sampleModel),
                    onSelectInteractionMode = {},
                    onSetPreference = { _, _, _, _ -> },
                    onRecheckCoreModel = { recheckClicks++ },
                    onReverifyCoreModel = { verifyClicks++ },
                    onNavigate = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Packaged (Recovered via APK ZIP)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("atlas_core_discovery_trace").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("recheck_core_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(1, recheckClicks)
        assertEquals(0, verifyClicks)
    }

    @Test
    fun `21_manifest enforces immutable commit SHA-1 and pinned Hugging Face GGUF URL`() {
        val canonical = AtlasModelManifest.canonical
        assertTrue(
            "Immutable commit must be a 40-char lowercase SHA-1",
            Regex("^[0-9a-f]{40}$").matches(canonical.immutableCommit)
        )
        assertTrue(
            "Pinned URL must point strictly to HTTPS Hugging Face resolve endpoint at immutable commit",
            canonical.pinnedUrl.startsWith("https://huggingface.co/${canonical.sourceRepository}/resolve/${canonical.immutableCommit}/")
        )
        assertTrue(canonical.pinnedUrl.endsWith("/${canonical.originalFilename}"))
    }
}
