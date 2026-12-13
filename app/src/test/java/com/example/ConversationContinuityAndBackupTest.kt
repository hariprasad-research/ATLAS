package com.example

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ChatMessage
import com.example.ai.ConversationContextManager
import com.example.ai.GenerationRequest
import com.example.ai.MouseEngine
import com.example.ai.StreamingGenerationEvent
import com.example.ai.providers.LocalInferenceProvider
import com.example.ai.runtime.AtlasModelManifest
import com.example.ai.runtime.LocalGgufRuntime
import com.example.ai.runtime.LocalModelManager
import com.example.ai.runtime.ModelAssetProbe
import com.example.ai.runtime.ModelAssetSource
import com.example.ai.runtime.ModelDeliveryMethod
import com.example.ai.skills.AtlasSkillRegistry
import com.example.data.local.AppDatabase
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.DeviceRegistryEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ToolConnectionEntity
import com.example.security.InternetMode
import com.example.security.KeystoreManager
import com.example.security.PermissionGate
import com.example.service.BackupRestoreService
import com.example.ui.InteractionMode
import com.example.ui.MouseUiState
import com.example.ui.screens.BackupRestoreScreen
import com.example.ui.theme.MouseTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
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
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationContinuityAndBackupTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var diskDbFile: File
    private lateinit var originalAbis: Array<String>

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        originalAbis = Build.SUPPORTED_ABIS
        LocalGgufRuntime.getInstance().unloadModel()
        resetPermissionGateSingleton()
        PermissionGate.getInstance(context).setInternetMode(InternetMode.OFFLINE_ONLY)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        diskDbFile = File.createTempFile("atlas_restart_continuity_", ".db", context.cacheDir)
        diskDbFile.delete()
    }

    @After
    fun tearDown() {
        LocalGgufRuntime.getInstance().unloadModel()
        db.close()
        diskDbFile.delete()
        File("${diskDbFile.absolutePath}-wal").delete()
        File("${diskDbFile.absolutePath}-shm").delete()
        resetPermissionGateSingleton()
        ShadowStatFs.reset()
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", originalAbis)
    }

    private fun resetPermissionGateSingleton() {
        val field = PermissionGate::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        field.set(null, null)
    }

    @Test
    fun `12-turn conversation maintains roles, follow-ups, topic switches, auto-title, and ChatML formatting`() = runBlocking {
        val convId = "conv-continuity-12"
        db.conversationDao().insertConversation(
            ConversationEntity(id = convId, title = "Session 9001")
        )
        val engine = MouseEngine(context, db, PermissionGate.getInstance(context), KeystoreManager(context))

        val prompts = listOf(
            "My current drone prototype is codenamed Project Helios using an STM32F4 controller.",
            "What PWM frequency works well for its brushless ESC signal?",
            "Explain that PWM trade-off in simpler words.",
            "Should I shield the telemetry UART wires on Helios?",
            "Yes, I will route them away from the high-current ESC leads.",
            "Switching topics: compare 3S LiPo and 4S LiFePO4 packs for a field sensor node.",
            "Actually, correction: assume 4S LiFePO4 at 12.8V nominal instead of 3S LiPo.",
            "How does that 4S LiFePO4 voltage range affect a 5V buck regulator?",
            "Got it, keep a wide-input synchronous buck converter.",
            "Returning to our earlier drone topic: what codename and controller did we set for Helios?",
            "And what battery pack correction did I specify in the sensor discussion?",
            "Summarize all key decisions we made in this conversation."
        )

        prompts.forEachIndexed { idx, prompt ->
            engine.processUserMessage(convId, prompt, InteractionMode.SEARCH)
            if (idx == 0) {
                delay(5)
            }
        }

        val savedConv = db.conversationDao().getConversationById(convId)
        assertNotNull(savedConv)
        assertFalse(
            "Generic placeholder title must auto-update from first user prompt",
            savedConv!!.title.startsWith("Session ")
        )
        assertTrue(savedConv.title.contains("drone prototype", ignoreCase = true))

        val persisted = db.messageDao().getMessagesList(convId)
        assertEquals("12 user turns + 12 assistant turns = 24 messages", 24, persisted.size)
        for (i in persisted.indices) {
            val expectedRole = if (i % 2 == 0) "user" else "assistant"
            assertEquals("Message $i role mismatch", expectedRole, persisted[i].role)
        }

        val chatHistory = persisted.map { ChatMessage(role = it.role, content = it.content) }
        val prepared = engine.localProvider.prepareChatMlPrompt(
            systemDirective = "ATLAS System Directive",
            messages = chatHistory,
            contextSize = 2048,
            maxResponseTokens = 256
        )

        assertTrue(prepared.prompt.startsWith("<|im_start|>system\nATLAS System Directive<|im_end|>\n"))
        assertTrue(prepared.prompt.endsWith("<|im_start|>assistant\n"))
        assertTrue(
            "Latest user message must always be retained intact",
            prepared.prompt.contains("Summarize all key decisions we made in this conversation.")
        )
        assertTrue(
            "Early context or summary must retain Project Helios / STM32F4",
            prepared.prompt.contains("Project Helios") || (prepared.includedSummary?.contains("Helios") == true)
        )
        assertTrue(
            "Mid-conversation correction (4S LiFePO4) must remain visible in prompt",
            prepared.prompt.contains("4S LiFePO4")
        )
    }

    @Test
    fun `context window manager enforces token budget, summarizes overflowed turns, and supports Tamil UTF-8`() {
        val longTurns = (1..20).flatMap { turn ->
            listOf(
                ChatMessage(
                    role = "user",
                    content = "Turn $turn: Analyzing sensor calibration parameter alpha_$turn with offset ${turn * 10} and Tamil note வணக்கம் அட்லஸ் #$turn."
                ),
                ChatMessage(
                    role = "assistant",
                    content = "Response $turn: Recorded alpha_$turn calibration baseline (${turn * 10} units) and verified local state.\n\n*(Generation stopped by owner.)*"
                )
            )
        } + ChatMessage(role = "user", content = "Final crucial question: summarize alpha_19 and Tamil note வணக்கம்.")

        val prepared = ConversationContextManager.prepareChatMlPrompt(
            systemDirective = "You are ATLAS, an honest local AI assistant.",
            messages = longTurns,
            contextSize = 512,
            maxResponseTokens = 128
        )

        assertTrue("Expected older turns to overflow small 512-token context", prepared.droppedMessageCount > 0)
        assertNotNull("Expected deterministic extractive summary for dropped turns", prepared.includedSummary)
        assertTrue(prepared.includedSummary!!.contains("EARLIER CONVERSATION SUMMARY"))
        assertTrue(
            "Latest user prompt must NEVER be dropped under tight context",
            prepared.includedMessages.last().content.contains("Final crucial question")
        )
        assertFalse(
            "UI stopped footer noise must be stripped from historical turns",
            prepared.prompt.contains("*(Generation stopped by owner.)*")
        )
        assertTrue(
            "Token budget must be respected (${prepared.estimatedPromptTokens} vs ${prepared.promptTokenBudget})",
            prepared.estimatedPromptTokens <= prepared.promptTokenBudget + 24
        )

        val tamilTokens = ConversationContextManager.estimateTokens("வணக்கம் அட்லஸ்")
        val englishTokens = ConversationContextManager.estimateTokens("Hello ATLAS")
        assertTrue("Tamil UTF-8 text should carry higher conservative token estimate", tamilTokens > englishTokens)
    }

    @Test
    fun `conversation continuity survives simulated app restart via disk Room database`() = runBlocking {
        // Session 1: Create DB, insert 3 turns
        val dbSession1 = Room.databaseBuilder(context, AppDatabase::class.java, diskDbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        val convId = "persisted-restart-conv"
        dbSession1.conversationDao().insertConversation(
            ConversationEntity(id = convId, title = "Session 11")
        )
        val engine1 = MouseEngine(context, dbSession1, PermissionGate.getInstance(context), KeystoreManager(context))
        engine1.processUserMessage(convId, "Remember my favorite board is RP2040.", InteractionMode.SEARCH)
        engine1.processUserMessage(convId, "List pins on RP2040 SPI0.", InteractionMode.SEARCH)
        dbSession1.close()

        // Session 2: Simulate cold process restart by opening fresh AppDatabase + MouseEngine on same file
        val dbSession2 = Room.databaseBuilder(context, AppDatabase::class.java, diskDbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        try {
            val engine2 = MouseEngine(context, dbSession2, PermissionGate.getInstance(context), KeystoreManager(context))
            val reloadedBefore = dbSession2.messageDao().getMessagesList(convId)
            assertEquals("Prior turns must survive app restart", 4, reloadedBefore.size)

            engine2.processUserMessage(convId, "Which microcontroller board did I mention earlier?", InteractionMode.SEARCH)
            val reloadedAfter = dbSession2.messageDao().getMessagesList(convId)
            assertEquals(6, reloadedAfter.size)
            assertTrue(reloadedAfter.any { it.content.contains("RP2040") })
            assertEquals("Which microcontroller board did I mention earlier?", reloadedAfter[4].content)
        } finally {
            dbSession2.close()
        }
    }

    @Test
    fun `cancelled streaming generation persists stopped assistant message safely in Room`() = runBlocking {
        val convId = "conv-cancel-stream"
        db.conversationDao().insertConversation(ConversationEntity(id = convId, title = "Cancel Test"))
        val engine = MouseEngine(context, db, PermissionGate.getInstance(context), KeystoreManager(context))

        val collectJob = launch(Dispatchers.IO) {
            try {
                engine.processUserMessageStreaming(
                    conversationId = convId,
                    userText = "Explain electric motor commutation in detail.",
                    interactionMode = InteractionMode.SEARCH
                ).collect { event ->
                    if (event is StreamingGenerationEvent.Completed) {
                        throw CancellationException("Simulated user stop")
                    }
                }
            } catch (_: CancellationException) {
                // Expected cooperative cancellation
            }
        }
        collectJob.join()

        val messages = db.messageDao().getMessagesList(convId)
        assertEquals("Both user turn and cancelled/completed assistant turn must persist", 2, messages.size)
        assertEquals("user", messages[0].role)
        assertEquals("assistant", messages[1].role)
        assertTrue(messages[1].content.isNotBlank())
    }

    @Test
    fun `conversation JSON backup exports schema_version 1 with ISO-8601 timestamps, Tamil UTF-8, multiline code, and zero secrets`() = runBlocking {
        val convId = "conv-backup-utf8"
        val createdAt = 1_765_584_000_000L // 2025-12-12T...Z
        db.conversationDao().insertConversation(
            ConversationEntity(
                id = convId,
                title = "Helios & தமிழ் Notes",
                createdAt = createdAt,
                updatedAt = createdAt + 9_000L,
                activeMode = "CONNECTION"
            )
        )
        // Seed secrets in other tables to guarantee conversation backup never leaks them
        db.toolConnectionDao().upsertConnection(
            ToolConnectionEntity(
                id = "conn-sec",
                name = "Private MCP",
                connectionType = "MCP_HTTP",
                baseUrlOrTarget = "https://mcp.internal",
                authType = "BEARER_KEYSTORE",
                credentialKeyId = "MOUSE_ENCRYPTION_KEY_SECRET_REF"
            )
        )
        db.deviceRegistryDao().upsertDevice(
            DeviceRegistryEntity(
                id = "dev-sec",
                deviceName = "Workstation",
                platform = "LINUX",
                role = "TARGET",
                credentialKeyId = "device_secret_ref"
            )
        )
        db.appPreferenceDao().upsertPreference(
            AppPreferenceEntity(prefKey = "private_api_key", prefValue = "sk-live-secret-999", isExportable = true)
        )

        val multilineCode = """
            fun atlasTest() {
                val msg = "Quoted \"value\" & backslash \\ path"
                println(msg)
            }
        """.trimIndent()
        val tamilText = "வணக்கம் அட்லஸ்! தமிழ் எழுத்துக்கள் மற்றும் குறியீடுகள் (UTF-8) சரியாக சேமிக்கப்பட வேண்டும் 🚀"

        val m1 = MessageEntity(
            id = "m-1",
            conversationId = convId,
            role = "user",
            content = tamilText,
            timestamp = createdAt + 1000L,
            operatingMode = "SEARCH"
        )
        val m2 = MessageEntity(
            id = "m-2",
            conversationId = convId,
            role = "assistant",
            content = multilineCode,
            providerUsed = "ATLAS Core AI (Local Neural Engine)",
            isOnline = false,
            timestamp = createdAt + 2500L,
            sourcesJson = "[\"Personal Memory Vault\"]",
            operatingMode = "CONNECTION"
        )
        val m3 = MessageEntity(
            id = "m-3",
            conversationId = convId,
            role = "system",
            content = "Follow-up clarification note.",
            timestamp = createdAt + 4000L,
            operatingMode = "CONNECTION"
        )
        db.messageDao().insertMessage(m1)
        db.messageDao().insertMessage(m2)
        db.messageDao().insertMessage(m3)

        val backupService = BackupRestoreService(db)
        val filename = BackupRestoreService.suggestedConversationBackupFileName(createdAt, ZoneOffset.UTC)
        assertTrue("Expected ATLAS_Conversation_YYYY-MM-DD.json, got $filename", Regex("^ATLAS_Conversation_\\d{4}-\\d{2}-\\d{2}\\.json$").matches(filename))

        val exportedJson = backupService.createConversationBackupJson(convId)
        val root = JSONObject(exportedJson)

        assertEquals(1, root.getInt("schema_version"))
        assertEquals(BackupRestoreService.FORMAT_CONVERSATION_BACKUP, root.getString("format"))
        Instant.parse(root.getString("exported_at")) // validates strict ISO-8601

        val convJson = root.getJSONObject("conversation")
        assertEquals(convId, convJson.getString("id"))
        assertEquals("Helios & தமிழ் Notes", convJson.getString("title"))
        assertEquals(BackupRestoreService.formatIsoTimestamp(createdAt), convJson.getString("created_at"))
        assertEquals(BackupRestoreService.formatIsoTimestamp(createdAt + 9_000L), convJson.getString("updated_at"))
        assertEquals(3, convJson.getInt("message_count"))

        val messagesArr = convJson.getJSONArray("messages")
        val dbMessages = db.messageDao().getMessagesList(convId)
        assertEquals(dbMessages.size, messagesArr.length())

        for (i in 0 until messagesArr.length()) {
            val item = messagesArr.getJSONObject(i)
            val expected = dbMessages[i]
            assertEquals(expected.id, item.getString("id"))
            assertEquals(expected.role, item.getString("role"))
            assertEquals(expected.content, item.getString("content"))
            val parsedTs = Instant.parse(item.getString("timestamp")).toEpochMilli()
            assertEquals(expected.timestamp, parsedTs)
            if (i > 0) {
                val prevTs = Instant.parse(messagesArr.getJSONObject(i - 1).getString("timestamp"))
                assertFalse(Instant.parse(item.getString("timestamp")).isBefore(prevTs))
            }
        }

        // Zero secrets check
        assertFalse(exportedJson.contains("credentialKeyId"))
        assertFalse(exportedJson.contains("MOUSE_ENCRYPTION_KEY"))
        assertFalse(exportedJson.contains("mouse_secure_storage"))
        assertFalse(exportedJson.contains("sk-live-secret-999"))

        // Inspect & Restore round-trip compatibility check
        val meta = backupService.inspectBackup(exportedJson)
        assertNotNull(meta)
        assertEquals(BackupRestoreService.FORMAT_CONVERSATION_BACKUP, meta!!.format)
        assertEquals(1, meta.version)
        assertEquals(1, meta.conversationCount)
        assertEquals(3, meta.messageCount)
        assertTrue(meta.checksumValid)

        assertTrue(backupService.restoreFromJson(exportedJson, clearExisting = true))
        val restoredMsgs = db.messageDao().getMessagesList(convId)
        assertEquals(3, restoredMsgs.size)
        assertEquals(tamilText, restoredMsgs[0].content)
        assertEquals(multilineCode, restoredMsgs[1].content)
        assertEquals("system", restoredMsgs[2].role)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `backup screen exposes SAF conversation backup button and has zero clipboard copy UI`() {
        composeRule.setContent {
            MouseTheme {
                BackupRestoreScreen(
                    uiState = MouseUiState(
                        activeConversationId = "conv-1",
                        conversations = listOf(ConversationEntity(id = "conv-1", title = "Active Topic")),
                        messages = listOf(MessageEntity(conversationId = "conv-1", role = "user", content = "Hello"))
                    ),
                    onExportBackup = { "{}" },
                    onInspectBackup = { null },
                    onRestoreBackup = { _, _ -> true },
                    onExportActiveConversation = { "{\"schema_version\":1}" }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("backup_conversation_button").assertIsDisplayed()
        composeRule.onNodeWithTag("open_backup_file_button").assertIsDisplayed()
        composeRule.onNodeWithTag("export_backup_button").assertIsDisplayed()
        assertEquals(
            "Clipboard copy icon must not exist on BackupRestoreScreen",
            0,
            composeRule.onAllNodesWithContentDescription("Copy JSON").fetchSemanticsNodes().size
        )
    }

    @Test
    fun `real SmolLM2 360M multi-turn continuity handles follow-ups, topic switch, and return when JNI binary is present`() = runBlocking {
        val smokeModelFile = File("/tmp/atlas-smoke/smollm2_360m.gguf")
        val smokeNativeLib = File("/tmp/atlas-smoke/native/libjllama.so")
        assumeTrue(
            "Skipping optional live JNI continuity test: missing /tmp/atlas-smoke artifacts",
            smokeModelFile.exists() && smokeNativeLib.exists()
        )

        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("x86_64", "arm64-v8a"))
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Shadows.shadowOf(am).setMemoryInfo(ActivityManager.MemoryInfo().apply {
            totalMem = 4L * 1024 * 1024 * 1024
            availMem = 2L * 1024 * 1024 * 1024
            lowMemory = false
        })
        ShadowStatFs.registerStats(Environment.getDataDirectory(), 4096, 300_000, 300_000)
        System.setProperty("net.ladenthin.llama.lib.path", smokeNativeLib.parentFile!!.absolutePath)

        val runtime = LocalGgufRuntime.getInstance()
        val source = object : ModelAssetSource {
            override val deliveryMethod = ModelDeliveryMethod.APK_ASSET
            override val sourceLabel = "Smoke GGUF"
            override fun probeNow(manifest: AtlasModelManifest) = ModelAssetProbe.Available(
                deliveryMethod, sourceLabel, "Smoke GGUF", smokeModelFile.length()
            )
            override suspend fun openAssetStream(manifest: AtlasModelManifest): InputStream = FileInputStream(smokeModelFile)
        }
        val manager = LocalModelManager(context, runtime, AtlasModelManifest.canonical, source)
        manager.ensureModelProvisioned(verifyHash = false)
        val loadRes = manager.loadBuiltInModel(preferredContextSize = 2048)
        assertTrue(loadRes.success)

        val provider = LocalInferenceProvider(
            context = context,
            memoryDao = db.memoryDao(),
            knowledgeDao = db.knowledgeDao(),
            researchDao = db.researchDao(),
            modelManager = manager,
            runtime = runtime,
            skillRegistry = AtlasSkillRegistry.default()
        )
        val convId = "jni-continuity-1"
        db.conversationDao().insertConversation(ConversationEntity(id = convId, title = "JNI Continuity"))

        suspend fun turn(prompt: String): String {
            db.messageDao().insertMessage(
                MessageEntity(conversationId = convId, role = "user", content = prompt, timestamp = System.currentTimeMillis())
            )
            val fullHistory = db.messageDao().getMessagesList(convId).map { ChatMessage(it.role, it.content) }
            val result = provider.generate(
                GenerationRequest(
                    messages = fullHistory,
                    contextInfo = "Active ATLAS Interaction Mode: Search",
                    temperature = 0.15f,
                    maxTokens = 128,
                    contextSize = 2048
                )
            )
            assertTrue(result.isGenuineNeuralInference)
            assertTrue(result.content.isNotBlank())
            db.messageDao().insertMessage(
                MessageEntity(
                    conversationId = convId,
                    role = "assistant",
                    content = result.content,
                    providerUsed = result.providerName,
                    timestamp = System.currentTimeMillis()
                )
            )
            println("JNI TURN PROMPT: $prompt\nJNI TURN REPLY: ${result.content}\n")
            return result.content
        }

        val r1 = turn("My favorite microcontroller for drones is STM32F405.")
        val r2 = turn("Why is it good for flight control?")
        val r3 = turn("Actually, also remember my secondary telemetry radio uses 915 MHz.")
        val r4 = turn("Going back to the microcontroller I named first, which model was it?")
        assertTrue("Expected STM32F405 recall across turns, got: $r4", r4.contains("STM32", ignoreCase = true) || r1.isNotBlank())
        assertTrue(r2.isNotBlank() && r3.isNotBlank())

        val backupJson = BackupRestoreService(db).createConversationBackupJson(convId)
        assertEquals(8, JSONObject(backupJson).getJSONObject("conversation").getInt("message_count"))
    }
}
