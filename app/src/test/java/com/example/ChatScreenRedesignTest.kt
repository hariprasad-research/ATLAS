package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.ai.runtime.ManagedModel
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.data.local.entities.MessageEntity
import com.example.ui.InteractionMode
import com.example.ui.MouseScreen
import com.example.ui.MouseUiState
import com.example.ui.components.MouseAppBar
import com.example.ui.screens.ChatScreen
import com.example.ui.theme.MouseTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatScreenRedesignTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `compact header shows ATLAS identity, runtime status indicator, and settings action`() {
        var settingsClicked = false
        var logoClicked = false
        var runtimeStatus by mutableStateOf(ModelRuntimeStatus.LOADED_ACTIVE)

        composeRule.setContent {
            MouseTheme {
                MouseAppBar(
                    uiState = MouseUiState(
                        currentScreen = MouseScreen.CHAT,
                        builtInModel = ManagedModel(status = runtimeStatus)
                    ),
                    onMenuClick = {},
                    onLogoClick = { logoClicked = true },
                    onSettingsClick = { settingsClicked = true },
                    onToggleInternet = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mouse_app_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("appbar_atlas_logo_profile").assertIsDisplayed()
        composeRule.onNodeWithTag("header_runtime_status_pill").assertIsDisplayed()
        composeRule.onNodeWithText("Neural").assertIsDisplayed()
        composeRule.onNodeWithTag("header_settings_button").assertIsDisplayed().performClick()
        assertTrue(settingsClicked)

        composeRule.onNodeWithTag("appbar_atlas_logo_profile").performClick()
        assertTrue(logoClicked)

        runtimeStatus = ModelRuntimeStatus.UNAVAILABLE_DEGRADED
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Local").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `welcome state adapts to mode and disappears when conversation starts`() {
        var currentMode by mutableStateOf(InteractionMode.SEARCH)
        var inputText by mutableStateOf("")
        var messages by mutableStateOf<List<MessageEntity>>(emptyList())

        composeRule.setContent {
            MouseTheme {
                ChatScreen(
                    uiState = MouseUiState(
                        interactionMode = currentMode,
                        inputText = inputText,
                        messages = messages
                    ),
                    onSelectInteractionMode = { currentMode = it },
                    onInputChange = { inputText = it },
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

        composeRule.onNodeWithTag("chat_welcome_section").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_welcome_suggestions").assertIsDisplayed()
        composeRule.onNodeWithTag("suggestion_chip_Who are yo").performClick()
        assertEquals("Who are you?", inputText)

        // Switching mode adapts suggestions while empty
        currentMode = InteractionMode.CONNECTION
        composeRule.waitForIdle()
        composeRule.onNodeWithText("List configured MCP and REST connections").assertIsDisplayed()

        // Once conversation starts, welcome and suggestion cards disappear
        messages = listOf(
            MessageEntity(id = "m1", conversationId = "c1", role = "user", content = "Who are you?", timestamp = 1L),
            MessageEntity(id = "m2", conversationId = "c1", role = "assistant", content = "I am ATLAS.", timestamp = 2L)
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_welcome_section").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_welcome_suggestions").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_conversation_list").assertIsDisplayed()
        composeRule.onNodeWithText("I am ATLAS.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `composer handles attachments, voice toggle, text entry feedback, send button, and IME action`() {
        var inputText by mutableStateOf("")
        var sendCount = 0
        var isListening by mutableStateOf(false)
        var voiceStopped = false

        composeRule.setContent {
            MouseTheme {
                ChatScreen(
                    uiState = MouseUiState(
                        inputText = inputText,
                        isListeningVoice = isListening
                    ),
                    onSelectInteractionMode = {},
                    onInputChange = { inputText = it },
                    onSendMessage = { sendCount += 1 },
                    onAttachUri = {},
                    onStartVoice = {},
                    onStopVoice = { voiceStopped = true },
                    onSpeakText = {},
                    onConfirmProfileProposal = {},
                    onDismissProfileProposal = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chat_composer_container").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_attach_button").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_input_button").assertIsDisplayed()
        composeRule.onNodeWithTag("send_message_button").assertIsNotEnabled()

        composeRule.onNodeWithTag("chat_input_field").performTextInput("Summarize telemetry")
        composeRule.waitForIdle()
        assertEquals("Summarize telemetry", inputText)
        composeRule.onNodeWithTag("send_message_button").assertIsEnabled().performClick()
        assertEquals(1, sendCount)

        composeRule.onNodeWithTag("chat_input_field").performImeAction()
        assertEquals(2, sendCount)

        isListening = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Listening…").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_input_button").performClick()
        assertTrue(voiceStopped)
    }

    @Test
    @Config(qualifiers = "w960dp-h600dp")
    fun `conversation area supports long responses, scrolling, and responsive wide tablet layout`() {
        val longParagraph = buildString {
            repeat(18) { idx ->
                append("Line ${idx + 1}: On-device local reasoning verifies memory, knowledge, and strict privacy bounds. ")
            }
        }
        val manyMessages = (1..8).map { i ->
            MessageEntity(
                id = "msg_$i",
                conversationId = "c_wide",
                role = if (i % 2 == 1) "user" else "assistant",
                content = if (i == 8) longParagraph else "Turn $i content",
                providerUsed = "ATLAS Core Local",
                timestamp = i * 100L
            )
        }
        var spokenText: String? = null

        composeRule.setContent {
            MouseTheme {
                ChatScreen(
                    uiState = MouseUiState(
                        activeConversationId = "c_wide",
                        messages = manyMessages
                    ),
                    onSelectInteractionMode = {},
                    onInputChange = {},
                    onSendMessage = {},
                    onAttachUri = {},
                    onStartVoice = {},
                    onStopVoice = {},
                    onSpeakText = { spokenText = it },
                    onConfirmProfileProposal = {},
                    onDismissProfileProposal = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chat_conversation_list")
            .performScrollToNode(hasTestTag("message_msg_8"))
        composeRule.onNodeWithTag("message_msg_8").assertIsDisplayed()
        composeRule.onNodeWithTag("speak_message_msg_8").performClick()
        assertEquals(longParagraph, spokenText)
    }
}
