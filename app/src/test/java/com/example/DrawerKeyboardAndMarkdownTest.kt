package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.font.FontWeight
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ChatMessage
import com.example.ai.CoreAiReadiness
import com.example.ai.GenerationRequest
import com.example.ai.providers.LocalInferenceProvider
import com.example.ai.runtime.LocalGgufRuntime
import com.example.ai.runtime.LocalModelManager
import com.example.ai.runtime.ManagedModel
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.data.local.AppDatabase
import com.example.data.local.entities.MessageEntity
import com.example.ui.InteractionMode
import com.example.ui.MouseScreen
import com.example.ui.MouseUiState
import com.example.ui.MouseViewModel
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MouseTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrawerKeyboardAndMarkdownTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    private class TrackingKeyboardController : SoftwareKeyboardController {
        var showCount = 0
        var hideCount = 0
        override fun show() {
            showCount++
        }
        override fun hide() {
            hideCount++
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LocalGgufRuntime.getInstance().unloadModel()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        LocalGgufRuntime.getInstance().unloadModel()
        db.close()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `drawer open hides keyboard, clears focus, scrolls to last item, handles Back before navigation, and restores chat input`() {
        val fakeKeyboard = TrackingKeyboardController()
        val viewModel = MouseViewModel(composeRule.activity.application)

        composeRule.setContent {
            MouseTheme {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides fakeKeyboard) {
                    MouseMainApp(viewModel = viewModel)
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Focus chat input & enter text
        composeRule.onNodeWithTag("chat_input_field").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input_field").assertIsFocused()

        // 2. Open drawer -> keyboard hides and input focus clears
        val hidesBeforeOpen = fakeKeyboard.hideCount
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Opening drawer must hide soft keyboard", fakeKeyboard.hideCount > hidesBeforeOpen)
        composeRule.onNodeWithTag("chat_input_field").assertIsNotFocused()
        composeRule.onNodeWithTag("drawer_scroll_container").assertIsDisplayed()

        // 3. Scroll inside drawer to bottom system destination (nav_about)
        composeRule.onNodeWithTag("section_system").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_about").performScrollTo().assertIsDisplayed()

        // 4. Select a destination -> navigates and closes drawer
        composeRule.onNodeWithTag("nav_memory").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(MouseScreen.MEMORY, viewModel.uiState.value.currentScreen)

        // 5. Re-open drawer on MEMORY and press Android Back -> closes drawer FIRST without leaving MEMORY
        composeRule.onNodeWithTag("drawer_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_scroll_container").assertIsDisplayed()

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(
            "Back press with drawer open must close drawer without leaving current screen",
            MouseScreen.MEMORY,
            viewModel.uiState.value.currentScreen
        )

        // 6. Second Back returns from MEMORY to CHAT, where input works normally again
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(MouseScreen.CHAT, viewModel.uiState.value.currentScreen)

        composeRule.onNodeWithTag("chat_input_field").performClick()
        composeRule.onNodeWithTag("chat_input_field").performTextInput("Resume typing normally")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input_field").assertIsFocused()
        assertEquals("Resume typing normally", viewModel.uiState.value.inputText)
    }

    @Test
    fun `greetings in degraded mode stay concise and exclude internal gguf or pad diagnostics`() = runBlocking {
        val manager = LocalModelManager(
            context = context,
            manifest = com.example.ai.runtime.AtlasModelManifest.canonical.copy(
                assetPath = "models/missing_unbundled_test.gguf",
                playAssetPackName = "missing_pad_pack"
            )
        )
        val provider = LocalInferenceProvider(
            context = context,
            memoryDao = db.memoryDao(),
            knowledgeDao = db.knowledgeDao(),
            researchDao = db.researchDao(),
            modelManager = manager
        )

        val availability = provider.checkAvailability()
        assertFalse(availability.isAvailable)
        assertEquals(CoreAiReadiness.DEGRADED_KNOWLEDGE_ONLY, availability.readiness)
        assertFalse(availability.reason.startsWith("NEURAL ACTIVE"))

        for (greeting in listOf("Hi", "Hello", "hhi")) {
            val res = provider.generate(GenerationRequest(messages = listOf(ChatMessage("user", greeting))))
            assertFalse(res.isGenuineNeuralInference)
            assertTrue("Greeting '$greeting' should be short and natural", res.content.length < 360)
            assertTrue("Greeting '$greeting' should disclose unavailable neural generation", res.content.contains("unavailable", ignoreCase = true))
            assertTrue("Greeting '$greeting' should mention Settings route", res.content.contains("Settings", ignoreCase = true))
            assertFalse("Must not leak GGUF file path", res.content.contains("smollm2_360m.gguf"))
            assertFalse("Must not leak PAD pack id", res.content.contains("smollm2_model"))
            assertFalse("Must not leak internal status enum", res.content.contains("UNAVAILABLE_DEGRADED"))
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `markdown rendering formats bold, headings, lists, inline code, and preserves literal stars inside code blocks`() {
        val markdownPayload = """
            ## Status Overview
            This reply includes **highlighted emphasis**, *subtle italics*, and `smollm2_runtime` inline code.

            - First **bullet** entry
            - Second bullet entry with **more detail**
            1. Ordered step one

            > Quote line with **emphasis**

            ```kotlin
            val keepRaw = "**literal_stars**"
            ```
        """.trimIndent()

        val msg = MessageEntity(
            id = "md_1",
            conversationId = "c_md",
            role = "assistant",
            content = markdownPayload,
            providerUsed = "ATLAS Core AI (Local Neural Engine)",
            confidence = 0.98f,
            timestamp = 100L
        )

        composeRule.setContent {
            MouseTheme {
                ChatScreen(
                    uiState = MouseUiState(
                        activeConversationId = "c_md",
                        builtInModel = ManagedModel(status = ModelRuntimeStatus.LOADED_ACTIVE),
                        messages = listOf(msg)
                    ),
                    onSelectInteractionMode = {},
                    onInputChange = {},
                    onSendMessage = {},
                    onAttachUri = {},
                    onStartVoice = {},
                    onStopVoice = {},
                    onSpeakText = {},
                    onConfirmProfileProposal = {},
                    onDismissProfileProposal = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Status Overview").assertIsDisplayed()
        composeRule.onNodeWithText("**highlighted emphasis**", substring = true).assertDoesNotExist()

        val emphasisNode = composeRule.onNodeWithText("highlighted emphasis", substring = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val annotated = emphasisNode.config[SemanticsProperties.Text].first()
        assertTrue(
            "Expected Bold SpanStyle for **highlighted emphasis**",
            annotated.spanStyles.any { it.item.fontWeight == FontWeight.Bold }
        )

        composeRule.onNodeWithTag("chat_conversation_list")
            .performScrollToNode(hasTestTag("markdown_code_block"))
        composeRule.onNodeWithTag("markdown_code_block").assertIsDisplayed()
        composeRule.onNodeWithText("val keepRaw = \"**literal_stars**\"", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Confidence 98%").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `degraded chat hides fabricated confidence, links to Core Settings, and Core Settings retains full technical diagnostics`() {
        var coreSettingsClicked = false
        val degradedMsg = MessageEntity(
            id = "deg_1",
            conversationId = "c_deg",
            role = "assistant",
            content = "Hello! How can I help you today?\n\nNeural generation is currently unavailable, so I am replying using local knowledge mode rather than an LLM.",
            providerUsed = "ATLAS Core Knowledge Engine",
            sourcesJson = """["Degraded Mode: Local Knowledge Fallback (No Neural GGUF Inference)"]""",
            confidence = 0.35f,
            timestamp = 100L
        )

        var showSettings by mutableStateOf(false)
        val rawDiagnosticError = "Bundled APK asset missing at assets/models/smollm2_360m.gguf; PAD pack smollm2_model not installed."

        composeRule.setContent {
            MouseTheme {
                if (!showSettings) {
                    ChatScreen(
                        uiState = MouseUiState(
                            activeConversationId = "c_deg",
                            interactionMode = InteractionMode.SEARCH,
                            builtInModel = ManagedModel(
                                status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED,
                                lastError = rawDiagnosticError
                            ),
                            messages = listOf(degradedMsg)
                        ),
                        onSelectInteractionMode = {},
                        onInputChange = {},
                        onSendMessage = {},
                        onAttachUri = {},
                        onStartVoice = {},
                        onStopVoice = {},
                        onSpeakText = {},
                        onConfirmProfileProposal = {},
                        onDismissProfileProposal = {},
                        onOpenCoreSettings = {
                            coreSettingsClicked = true
                            showSettings = true
                        }
                    )
                } else {
                    SettingsScreen(
                        uiState = MouseUiState(
                            builtInModel = ManagedModel(
                                status = ModelRuntimeStatus.UNAVAILABLE_DEGRADED,
                                lastError = rawDiagnosticError
                            )
                        ),
                        onSelectInteractionMode = {},
                        onSetPreference = { _, _, _, _ -> },
                        onNavigate = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Confidence 35%").assertDoesNotExist()
        composeRule.onNodeWithText("Local Knowledge Mode (No Neural Inference)").assertIsDisplayed()
        composeRule.onNodeWithTag("open_core_settings_chip_deg_1")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(coreSettingsClicked)
        composeRule.onNodeWithText("NEURAL ACTIVE").assertDoesNotExist()
        composeRule.onNodeWithText("UNAVAILABLE").assertIsDisplayed()
        composeRule.onNodeWithTag("atlas_core_diagnostic_error").assertIsDisplayed()
        composeRule.onNodeWithText(rawDiagnosticError).assertIsDisplayed()
    }
}
