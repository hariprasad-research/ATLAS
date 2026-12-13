package com.example

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.ai.StreamingGenerationEvent
import com.example.ai.runtime.LocalGgufRuntime
import com.example.data.local.AppDatabase
import com.example.security.AutonomyController
import com.example.security.InternetMode
import com.example.security.PermissionGate
import com.example.service.BackupRestoreService
import com.example.ui.MouseScreen
import com.example.ui.MouseViewModel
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EndToEndContinuityBackupValidationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Application
    private lateinit var safTempFile: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        LocalGgufRuntime.getInstance().unloadModel()
        AppDatabase.closeAndResetInstance()
        app.deleteDatabase(AppDatabase.DATABASE_NAME)
        resetSingletons()
        PermissionGate.getInstance(app).setInternetMode(InternetMode.OFFLINE_ONLY)
        safTempFile = File.createTempFile("ATLAS_SAF_Validation_", ".json", app.cacheDir)
        safTempFile.writeText("", Charsets.UTF_8)
    }

    @After
    fun tearDown() {
        LocalGgufRuntime.getInstance().unloadModel()
        AppDatabase.closeAndResetInstance()
        app.deleteDatabase(AppDatabase.DATABASE_NAME)
        safTempFile.delete()
        resetSingletons()
    }

    private fun resetSingletons() {
        val gateField = PermissionGate::class.java.getDeclaredField("INSTANCE")
        gateField.isAccessible = true
        gateField.set(null, null)

        val autoField = AutonomyController::class.java.getDeclaredField("INSTANCE")
        autoField.isAccessible = true
        autoField.set(null, null)
    }

    private fun waitUntil(timeoutMs: Long = 5000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            if (predicate()) return
            Thread.sleep(25)
        }
        composeRule.waitForIdle()
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `actual Chat UI 12-turn continuity, ViewModel DB restart, SAF JSON export-import parity, and cancellation`() {
        val viewModel1 = MouseViewModel(app)
        val activeViewModelState = androidx.compose.runtime.mutableStateOf(viewModel1)
        composeRule.setContent {
            MouseTheme {
                MouseMainApp(viewModel = activeViewModelState.value)
            }
        }
        composeRule.waitForIdle()

        // Start a clean conversation via drawer so title auto-naming and clean turn counts are exercised
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_backup_conversation_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("new_conversation_button").performScrollTo().performClick()
        waitUntil { viewModel1.uiState.value.activeConversationId.isNotBlank() && viewModel1.uiState.value.messages.isEmpty() }

        val activeConvId = viewModel1.uiState.value.activeConversationId
        val turns = listOf(
            "வணக்கம் அட்லஸ்! Project Orion uses an RP2350 controller 🚀",
            "What timer frequency suits RP2350 PWM output?",
            "Explain that in simpler words.",
            "Remember that my beacon battery is 3S LiFePO4.",
            "How many volts nominal does that 3S pack have?",
            "Switching topics: compare UART and SPI telemetry links.",
            "Correction: use RS-485 instead of raw UART for long cables.",
            "What termination resistor is standard for RS-485?",
            "Got it, 120 ohms at both ends.",
            "Returning to the earlier Project Orion topic: which controller did I choose?",
            "Also recap the Tamil greeting வணக்கம் அட்லஸ் and beacon battery pack."
        )

        turns.forEachIndexed { idx, prompt ->
            val expectedCount = (idx + 1) * 2
            composeRule.onNodeWithTag("chat_input_field").performTextInput(prompt)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("send_message_button").performClick()
            waitUntil {
                !viewModel1.uiState.value.isGenerating &&
                    viewModel1.uiState.value.messages.size >= expectedCount
            }
        }

        val session1Messages = runBlocking {
            viewModel1.database.messageDao().getMessagesList(activeConvId)
        }
        assertEquals("11 user + 11 assistant turns expected", 22, session1Messages.size)
        val session1Conv = runBlocking {
            viewModel1.database.conversationDao().getConversationById(activeConvId)
        }
        assertNotNull(session1Conv)
        assertFalse(session1Conv!!.title.startsWith("Conversation "))

        // Simulated App Restart: shut down ViewModel1 & Room singleton, create fresh ViewModel2 on same DB
        AppDatabase.closeAndResetInstance()
        val viewModel2 = MouseViewModel(app)
        composeRule.runOnUiThread {
            activeViewModelState.value = viewModel2
        }
        waitUntil { viewModel2.uiState.value.conversations.any { it.id == activeConvId } }
        composeRule.runOnUiThread {
            viewModel2.switchConversation(activeConvId)
        }
        waitUntil { viewModel2.uiState.value.messages.size == 22 }

        val reloadedMessages = viewModel2.uiState.value.messages
        assertEquals(session1Messages.map { it.id }, reloadedMessages.map { it.id })
        assertEquals(session1Messages.map { it.content }, reloadedMessages.map { it.content })

        // Turn 12 after restart via ChatScreen UI
        composeRule.onNodeWithTag("chat_input_field").performTextInput("Turn 12 post-restart: confirm Project Orion continuity.")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("send_message_button").performClick()
        waitUntil { !viewModel2.uiState.value.isGenerating && viewModel2.uiState.value.messages.size == 24 }

        // Export active conversation to SAF URI & verify overwrite guard + UTF-8 JSON schema
        val safUri = Uri.fromFile(safTempFile)
        val suggestedName = viewModel2.suggestedActiveConversationBackupFileName()
        assertTrue(Regex("^ATLAS_Conversation_\\d{4}-\\d{2}-\\d{2}\\.json$").matches(suggestedName))

        val exportedJson = runBlocking {
            assertFalse("Fresh empty SAF destination must not trigger overwrite warning", viewModel2.checkSafUriHasExistingContent(safUri))
            val json = viewModel2.exportActiveConversationBackupJson()
            assertTrue(viewModel2.writeTextToSafUri(safUri, json))
            assertTrue("Non-empty SAF destination must trigger overwrite guard", viewModel2.checkSafUriHasExistingContent(safUri))
            json
        }
        val readBackJson = runBlocking { viewModel2.readTextFromSafUri(safUri) }
        assertNotNull(readBackJson)
        assertEquals(exportedJson, readBackJson)

        val root = JSONObject(readBackJson!!)
        assertEquals(1, root.getInt("schema_version"))
        assertEquals(BackupRestoreService.FORMAT_CONVERSATION_BACKUP, root.getString("format"))
        Instant.parse(root.getString("exported_at"))
        val convObj = root.getJSONObject("conversation")
        assertEquals(24, convObj.getInt("message_count"))
        val jsonMessages = convObj.getJSONArray("messages")
        assertEquals(24, jsonMessages.length())
        assertTrue(jsonMessages.getJSONObject(0).getString("content").contains("வணக்கம் அட்லஸ்!"))
        assertTrue(jsonMessages.getJSONObject(0).getString("content").contains("🚀"))
        for (i in 1 until jsonMessages.length()) {
            val prev = Instant.parse(jsonMessages.getJSONObject(i - 1).getString("timestamp"))
            val curr = Instant.parse(jsonMessages.getJSONObject(i).getString("timestamp"))
            assertFalse("Messages must remain chronologically ordered", curr.isBefore(prev))
        }

        // Import exported JSON into a distinct test conversation ID via BackupRestoreScreen
        val originalBeforeRestore = runBlocking {
            viewModel2.database.messageDao().getMessagesList(activeConvId)
        }
        val testImportJson = JSONObject(readBackJson).apply {
            val c = getJSONObject("conversation")
            c.put("id", "imported-test-conv")
            c.put("title", "Imported Validation Copy")
            val recalculatedSha = BackupRestoreService.sha256Hex(BackupRestoreService.canonicalJson(c))
            put("payload_sha256", recalculatedSha)
        }.toString(2)

        composeRule.runOnUiThread {
            viewModel2.navigateTo(MouseScreen.BACKUP_RESTORE)
        }
        waitUntil { viewModel2.uiState.value.currentScreen == MouseScreen.BACKUP_RESTORE }

        composeRule.onNodeWithTag("restore_json_input").performScrollTo().performTextReplacement(testImportJson)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inspect_backup_button").performScrollTo().performClick()
        waitUntil {
            runCatching {
                composeRule.onNodeWithTag("backup_inspection_summary").performScrollTo().assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("trigger_restore_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Execute Restore").performClick()

        waitUntil {
            runBlocking {
                viewModel2.database.messageDao().getMessagesList("imported-test-conv").size == originalBeforeRestore.size
            }
        }
        val restoredMsgs = runBlocking {
            viewModel2.database.messageDao().getMessagesList("imported-test-conv")
        }
        assertEquals(originalBeforeRestore.size, restoredMsgs.size)
        for (i in originalBeforeRestore.indices) {
            assertEquals(originalBeforeRestore[i].role, restoredMsgs[i].role)
            assertEquals(originalBeforeRestore[i].content, restoredMsgs[i].content)
            assertEquals(originalBeforeRestore[i].timestamp, restoredMsgs[i].timestamp)
        }

        // Cancellation check: no duplicate messages persisted
        val cancelConvId = "cancel-dedup-conv"
        runBlocking {
            viewModel2.database.conversationDao().insertConversation(
                com.example.data.local.entities.ConversationEntity(id = cancelConvId, title = "Cancel Dedup")
            )
            val job = launch(Dispatchers.IO) {
                try {
                    viewModel2.mouseEngine.processUserMessageStreaming(
                        conversationId = cancelConvId,
                        userText = "Generate a detailed list and stop."
                    ).collect { ev ->
                        if (ev is StreamingGenerationEvent.Completed) {
                            throw CancellationException("User tapped stop")
                        }
                    }
                } catch (_: CancellationException) {
                }
            }
            job.join()
        }
        val cancelMsgs = runBlocking { viewModel2.database.messageDao().getMessagesList(cancelConvId) }
        assertEquals("Exactly 1 user + 1 assistant message must exist without duplicates", 2, cancelMsgs.size)
        assertEquals(listOf("user", "assistant"), cancelMsgs.map { it.role })
    }
}
