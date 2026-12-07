package com.example

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ChatMessage
import com.example.ai.GenerationRequest
import com.example.ai.GenerationResult
import com.example.ai.MouseEngine
import com.example.ai.StreamingGenerationEvent
import com.example.ai.providers.LocalInferenceProvider
import com.example.ai.runtime.AtlasModelManifest
import com.example.ai.runtime.LocalGgufRuntime
import com.example.ai.runtime.LocalModelManager
import com.example.ai.runtime.ModelAssetProbe
import com.example.ai.runtime.ModelAssetSource
import com.example.ai.runtime.ModelDeliveryMethod
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.ai.skills.AtlasSkillRegistry
import com.example.data.local.AppDatabase
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.security.AutonomyController
import com.example.security.CoreGovernanceController
import com.example.security.InternetMode
import com.example.security.KeystoreManager
import com.example.security.NetworkAuditTracker
import com.example.security.PermissionGate
import com.example.security.RequestSource
import com.example.ui.InteractionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real end-to-end smoke test executing genuine llama.cpp (net.ladenthin:llama-android) JNI inference
 * against the verified pinned SmolLM2 360M Instruct Q4_K_M GGUF artifact inside ATLAS's real pipeline.
 *
 * When executed in CI environments without a host Linux JNI binary / staged GGUF cache,
 * this test skips cleanly via JUnit Assume, while all deterministic unit suites run unconditionally.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmolLm2RealConversationSmokeTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var originalAbis: Array<String>

    private val smokeModelFile = File("/tmp/atlas-smoke/smollm2_360m.gguf")
    private val smokeNativeLib = File("/tmp/atlas-smoke/native/libjllama.so")

    private class LocalArtifactAssetSource(
        private val sourceFile: File
    ) : ModelAssetSource {
        val openCalls = AtomicInteger(0)
        override val deliveryMethod: ModelDeliveryMethod = ModelDeliveryMethod.APK_ASSET
        override val sourceLabel: String = "Pinned Local GGUF Artifact (${sourceFile.name})"

        override fun probeNow(manifest: AtlasModelManifest): ModelAssetProbe {
            return if (sourceFile.exists() && sourceFile.isFile) {
                ModelAssetProbe.Available(
                    deliveryMethod = deliveryMethod,
                    sourceLabel = sourceLabel,
                    detail = "Pinned artifact ${sourceFile.name} (${sourceFile.length()} bytes)",
                    knownByteSize = sourceFile.length()
                )
            } else {
                ModelAssetProbe.Unavailable(deliveryMethod, "Missing local artifact at ${sourceFile.absolutePath}")
            }
        }

        override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream {
            openCalls.incrementAndGet()
            return FileInputStream(sourceFile)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        originalAbis = Build.SUPPORTED_ABIS
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("x86_64", "arm64-v8a"))

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().apply {
            totalMem = 4L * 1024 * 1024 * 1024
            availMem = 2L * 1024 * 1024 * 1024
            lowMemory = false
        }
        Shadows.shadowOf(am).setMemoryInfo(memInfo)

        ShadowStatFs.registerStats(Environment.getDataDirectory(), 4096, 300_000, 300_000)

        resetSingletons()
        NetworkAuditTracker.clear()
        PermissionGate.getInstance(context).setInternetMode(InternetMode.OFFLINE_ONLY)
        LocalGgufRuntime.getInstance().unloadModel()
        File(context.filesDir, "models").deleteRecursively()

        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        LocalGgufRuntime.getInstance().unloadModel()
        File(context.filesDir, "models").deleteRecursively()
        db.close()
        resetSingletons()
        NetworkAuditTracker.clear()
        ShadowStatFs.reset()
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", originalAbis)
    }

    private fun resetSingletons() {
        val gateField = PermissionGate::class.java.getDeclaredField("INSTANCE")
        gateField.isAccessible = true
        gateField.set(null, null)

        val autoField = AutonomyController::class.java.getDeclaredField("INSTANCE")
        autoField.isAccessible = true
        autoField.set(null, null)
    }

    @Test
    fun `real SmolLM2 360M Q4_K_M executes genuine local inference for Tests A through F and cancellation`() = runBlocking {
        assumeTrue(
            "Skipping host JNI smoke test: missing ${smokeModelFile.absolutePath} or ${smokeNativeLib.absolutePath}",
            smokeModelFile.exists() && smokeNativeLib.exists()
        )
        System.setProperty("net.ladenthin.llama.lib.path", smokeNativeLib.parentFile!!.absolutePath)

        val runtime = LocalGgufRuntime.getInstance()
        val source = LocalArtifactAssetSource(smokeModelFile)
        val manager = LocalModelManager(
            context = context,
            runtime = runtime,
            manifest = AtlasModelManifest.canonical,
            assetSource = source
        )

        // 1. Provision & verify SHA-256 + GGUFv3 + reuse
        val provisioned = manager.ensureModelProvisioned(verifyHash = true)
        assertNotNull("Provisioned GGUF file must exist", provisioned)
        assertEquals(AtlasModelManifest.canonical.fileSizeBytes, provisioned!!.length())
        assertEquals(1, source.openCalls.get())

        val reused = manager.ensureModelProvisioned(verifyHash = false)
        assertEquals(provisioned.absolutePath, reused?.absolutePath)
        assertEquals("Reusing verified cached file must not re-stream asset", 1, source.openCalls.get())

        val stateBeforeLoad = manager.builtInModelState.value
        assertEquals(ModelRuntimeStatus.READY_STANDBY, stateBeforeLoad.status)
        assertEquals(true, stateBeforeLoad.isChecksumVerified)
        assertEquals(AtlasModelManifest.canonical.sha256, stateBeforeLoad.actualSha256)
        assertEquals(3, stateBeforeLoad.ggufVersion)
        assertEquals(290L, stateBeforeLoad.tensorCount)

        // 2. Load into real llama.cpp JNI runtime
        val loadResult = manager.loadBuiltInModel(preferredContextSize = 2048)
        assertTrue("Real GGUF load must succeed: ${loadResult.errorMessage}", loadResult.success)
        assertTrue(runtime.isModelLoaded)
        assertEquals(ModelRuntimeStatus.LOADED_ACTIVE, manager.builtInModelState.value.status)

        println("=== SMOKE TEST MODEL LOAD ===")
        println("Model: ${AtlasModelManifest.canonical.displayName} (${AtlasModelManifest.canonical.modelId})")
        println("Load Time: ${loadResult.loadTimeMs} ms | Memory Before=${loadResult.memoryBeforeMb} MB -> After=${loadResult.memoryAfterMb} MB (Delta=+${loadResult.memoryUsedMb} MB)")

        // Wire real MouseEngine using this loaded modelManager/runtime
        val gate = PermissionGate.getInstance(context)
        val keystore = KeystoreManager(context)
        val engine = MouseEngine(context, db, gate, keystore)
        // Ensure MouseEngine uses the exact loaded provider/manager
        val provider = LocalInferenceProvider(
            context = context,
            memoryDao = db.memoryDao(),
            knowledgeDao = db.knowledgeDao(),
            researchDao = db.researchDao(),
            modelManager = manager,
            runtime = runtime,
            skillRegistry = AtlasSkillRegistry.default()
        )

        // Verify LocalInferenceProvider availability truthfully reports NEURAL ACTIVE
        val avail = provider.checkAvailability()
        assertTrue(avail.isAvailable)
        assertTrue(avail.reason.startsWith("NEURAL ACTIVE"))

        // Prepare Room conversation & memory/knowledge entries for unified ATLAS pipeline
        db.conversationDao().insertConversation(ConversationEntity(id = "real-smoke-1", title = "SmolLM2 Smoke"))
        val startNetTs = System.currentTimeMillis()

        // Helper executing through real LocalInferenceProvider + conversation history stored in Room
        suspend fun runRealChatTurn(
            convId: String,
            testLabel: String,
            prompt: String,
            maxTokens: Int = 180,
            temperature: Float = 0.25f
        ): GenerationResult {
            db.messageDao().insertMessage(
                com.example.data.local.entities.MessageEntity(
                    conversationId = convId,
                    role = "user",
                    content = prompt,
                    timestamp = System.currentTimeMillis(),
                    operatingMode = InteractionMode.SEARCH.name
                )
            )
            val history = db.messageDao().getMessagesList(convId).takeLast(10).map {
                ChatMessage(role = it.role, content = it.content)
            }
            val events = provider.generateStreaming(
                GenerationRequest(
                    messages = history,
                    contextInfo = "Active ATLAS Interaction Mode: Search",
                    temperature = temperature,
                    maxTokens = maxTokens,
                    interactionMode = InteractionMode.SEARCH.name
                )
            ).toList()
            val tokensSeen = events.filterIsInstance<StreamingGenerationEvent.Token>().size
            val completed = events.filterIsInstance<StreamingGenerationEvent.Completed>().single().result
            assertTrue("$testLabel must execute genuine neural inference", completed.isGenuineNeuralInference)
            assertFalse("$testLabel must stay offline", completed.isOnline)
            assertTrue("$testLabel must emit streaming tokens", tokensSeen > 0)
            assertEquals("smollm2_360m", completed.modelId)
            assertTrue("$testLabel must have non-empty response", completed.content.isNotBlank())
            assertTrue("$testLabel must apply general conversation skill", completed.activeSkillIds.contains(AtlasSkillRegistry.GENERAL_CONVERSATION_SKILL_ID))

            db.messageDao().insertMessage(
                com.example.data.local.entities.MessageEntity(
                    conversationId = convId,
                    role = "assistant",
                    content = completed.content,
                    providerUsed = completed.providerName,
                    isOnline = false,
                    timestamp = System.currentTimeMillis(),
                    confidence = completed.confidence,
                    operatingMode = InteractionMode.SEARCH.name
                )
            )

            println("\n=== $testLabel ===")
            println("PROMPT: $prompt")
            println("SKILLS: ${completed.activeSkillIds}")
            println("METRICS: latency=${completed.latencyMs}ms, tokens=${completed.tokensGenerated}, tok/s=${"%.2f".format(completed.tokensPerSecond)}, peakRam=${completed.peakMemoryMb}MB, streamEvents=$tokensSeen")
            println("RESPONSE:\n${completed.content}")
            return completed
        }

        // Test A — Basic Greeting
        val resA = runRealChatTurn("real-smoke-1", "Test A — Basic Greeting", "Hi ATLAS.", maxTokens = 96, temperature = 0.2f)
        assertFalse(resA.content.contains("Degraded Mode", ignoreCase = true))

        // Test B — Assistant Identity
        val resB = runRealChatTurn("real-smoke-1", "Test B — Assistant Identity", "What is ATLAS?", maxTokens = 140, temperature = 0.2f)
        assertTrue(resB.content.contains("ATLAS", ignoreCase = true))

        // Test C — Simple Reasoning / Math (isolated conversation so small 360M isn't distracted by greeting history)
        db.conversationDao().insertConversation(ConversationEntity(id = "real-smoke-math", title = "Math"))
        val resC = runRealChatTurn("real-smoke-math", "Test C — Simple Math", "What is 25 multiplied by 16?", maxTokens = 96, temperature = 0.1f)
        assertTrue("Expected 400 in SmolLM2 answer for 25*16, got: ${resC.content}", resC.content.contains("400"))

        // Test D — General Explanation
        db.conversationDao().insertConversation(ConversationEntity(id = "real-smoke-bldc", title = "BLDC"))
        val resD = runRealChatTurn("real-smoke-bldc", "Test D — General Explanation (BLDC)", "Explain the basic working principle of a BLDC motor.", maxTokens = 256, temperature = 0.25f)
        assertTrue(resD.activeSkillIds.contains(AtlasSkillRegistry.SIMPLIFY_AND_EXPLAIN_SKILL_ID))

        // Test E — Multi-turn Context (same conversation right after BLDC)
        val resE = runRealChatTurn("real-smoke-bldc", "Test E — Multi-turn Simplification", "Explain that in simpler words.", maxTokens = 256, temperature = 0.25f)
        assertTrue(resE.activeSkillIds.contains(AtlasSkillRegistry.SIMPLIFY_AND_EXPLAIN_SKILL_ID))

        // Test F — Offline Inference with MouseEngine end-to-end & Room Memory/Knowledge recall
        gate.setInternetMode(InternetMode.OFFLINE_ONLY)
        db.conversationDao().insertConversation(ConversationEntity(id = "real-smoke-offline", title = "Offline"))
        db.memoryDao().insertMemory(MemoryEntity(category = "PROJECT", key = "drone_controller", content = "Uses STM32F4 flight controller", importance = 5))
        db.knowledgeDao().insertKnowledge(KnowledgeEntity(title = "BLDC ESC", category = "HARDWARE", content = "Electronic speed controllers commutate three-phase windings."))
        val offlineEngine = MouseEngine(context, db, gate, keystore)
        // localProvider in offlineEngine shares the singleton LocalGgufRuntime which already has the model loaded!
        assertTrue(offlineEngine.localProvider.isNeuralInferenceActive())
        val engineEvents = offlineEngine.processUserMessageStreaming(
            conversationId = "real-smoke-offline",
            userText = "Which flight controller does my drone project use?",
            interactionMode = InteractionMode.SEARCH,
            maxTokens = 96,
            temperature = 0.1f
        ).toList()
        val resF = (engineEvents.last() as StreamingGenerationEvent.Completed).result
        println("\n=== Test F — Offline MouseEngine Inference ===")
        println("PROMPT: Which flight controller does my drone project use?")
        println("METRICS: latency=${resF.latencyMs}ms, tokens=${resF.tokensGenerated}, tok/s=${"%.2f".format(resF.tokensPerSecond)}, peakRam=${resF.peakMemoryMb}MB")
        println("SOURCES: ${resF.sourcesUsed}")
        println("RESPONSE:\n${resF.content}")
        assertTrue(resF.isGenuineNeuralInference)
        assertFalse(resF.isOnline)
        assertEquals(0, NetworkAuditTracker.getEventsSince(startNetTs).size)

        // 3. Cancellation / Emergency Stop test during live generation
        db.conversationDao().insertConversation(ConversationEntity(id = "real-smoke-cancel", title = "Cancel"))
        var cancelResult: GenerationResult? = null
        val genJob = launch(Dispatchers.IO) {
            val events = provider.generateStreaming(
                GenerationRequest(
                    messages = listOf(ChatMessage("user", "Write a detailed step-by-step history of electric motors.")),
                    maxTokens = 256,
                    temperature = 0.4f
                )
            ).toList()
            cancelResult = (events.last() as StreamingGenerationEvent.Completed).result
        }
        // Wait briefly for native generation to start emitting, then trigger requestCancelGeneration
        val waitStart = System.currentTimeMillis()
        while (!runtime.isActivelyGenerating && System.currentTimeMillis() - waitStart < 3000L) {
            delay(15)
        }
        delay(120)
        runtime.requestCancelGeneration()
        genJob.join()
        assertNotNull("Cancelled generation should emit completion event cleanly", cancelResult)
        assertTrue("Cancellation flag must be set: $cancelResult", cancelResult!!.wasCancelled)
        assertFalse("Runtime must release isActivelyGenerating flag cleanly", runtime.isActivelyGenerating)
        println("\n=== Cancellation Test ===")
        println("wasCancelled=${cancelResult!!.wasCancelled}, contentPreview=${cancelResult!!.content.take(120)}")

        // 4. Emergency Stop governance halts MouseEngine and unloads when provisioning/loading is attempted
        val governance = CoreGovernanceController(db, keystore, gate, AutonomyController.getInstance(context), runtime)
        governance.initialize()
        governance.engageEmergencyStop("Smoke stop", RequestSource.OWNER_UI)
        assertTrue(gate.isEmergencyStopped())
        val blockedReply = offlineEngine.processUserMessage("real-smoke-offline", "Should be blocked", InteractionMode.SEARCH)
        assertEquals("ATLAS Emergency Stop Guard", blockedReply.providerUsed)
        assertFalse("Load under Emergency Stop must fail and unload active runtime", manager.loadBuiltInModel().success)
        assertFalse(runtime.isModelLoaded)
        assertTrue(governance.releaseEmergencyStop(RequestSource.OWNER_UI))
    }
}
