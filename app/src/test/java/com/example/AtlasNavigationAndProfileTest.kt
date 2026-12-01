package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.MouseEngine
import com.example.ai.PersonalProfileExtractor
import com.example.ai.ProfileProvenance
import com.example.ai.ProfileSectionType
import com.example.ai.StreamingGenerationEvent
import com.example.ai.runtime.ManagedModel
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.data.local.AppDatabase
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ResearchEntity
import com.example.security.KeystoreManager
import com.example.security.PermissionGate
import com.example.service.ResearchService
import com.example.ui.InteractionMode
import com.example.ui.MouseScreen
import com.example.ui.MouseUiState
import com.example.ui.components.AtlasNavigationContent
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.PersonalProfileScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MouseTheme
import kotlinx.coroutines.flow.toList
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AtlasNavigationAndProfileTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var testDb: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        testDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        testDb.close()
    }

    @Test
    fun `profile extractor classifies provenance honestly and marks empty sections unknown`() {
        val memories = listOf(
            MemoryEntity(
                id = "m1",
                category = "PERSONAL_FACT",
                key = "owner_name",
                content = "Hariprasad",
                importance = 5,
                sourceMode = "SEARCH"
            ),
            MemoryEntity(
                id = "m2",
                category = "PREFERENCE",
                key = "theme_style",
                content = "Prefer concise responses and dark cyan UI",
                importance = 4
            ),
            MemoryEntity(
                id = "m3",
                category = "PROJECT",
                key = "atlas_system",
                content = "Building ATLAS unified personal AI",
                importance = 5
            )
        )
        val research = listOf(
            ResearchEntity(
                id = "r1",
                question = "Rayleigh scattering in atmosphere",
                answer = "Shorter blue wavelengths scatter more strongly.",
                sourcesJson = "[\"Archive\"]",
                publisher = "ATLAS Local Archive",
                confidence = 0.9f,
                verificationStatus = "VERIFIED"
            )
        )

        val snapshot = PersonalProfileExtractor.buildProfile(
            memories = memories,
            knowledge = emptyList(),
            research = research,
            conversations = emptyList()
        )

        assertEquals(7, snapshot.sections.size)

        val identity = snapshot.sections.first { it.type == ProfileSectionType.IDENTITY }
        assertEquals(ProfileProvenance.CONFIRMED, identity.items.first().provenance)

        val prefs = snapshot.sections.first { it.type == ProfileSectionType.PREFERENCES }
        assertEquals(ProfileProvenance.USER_STATED_PREFERENCE, prefs.items.first().provenance)

        val interests = snapshot.sections.first { it.type == ProfileSectionType.INTERESTS }
        assertEquals(ProfileProvenance.INFERRED_PATTERN, interests.items.first().provenance)

        val goals = snapshot.sections.first { it.type == ProfileSectionType.GOALS }
        assertEquals(ProfileProvenance.UNKNOWN, goals.items.first().provenance)
    }

    @Test
    fun `profile proposal detection triggers only for declarative personal statements`() {
        val p1 = PersonalProfileExtractor.detectProfileProposal("I prefer structured technical summaries.")
        assertNotNull(p1)
        assertEquals("PREFERENCE", p1?.category)

        val p2 = PersonalProfileExtractor.detectProfileProposal("Who are you?")
        assertNull(p2)
    }

    @Test
    fun `unified atlas core engine shares one conversation and executes offline across all modes`() = runBlocking {
        val convId = "unified-conv-1"
        testDb.conversationDao().insertConversation(
            ConversationEntity(id = convId, title = "Unified Session")
        )
        val permGate = PermissionGate.getInstance(context)
        // Even if external connections are allowed, ATLAS Core AI remains strictly offline
        permGate.setMasterInternetPermission(true)

        val engine = MouseEngine(
            context = context,
            database = testDb,
            permissionGate = permGate,
            keystoreManager = KeystoreManager(context)
        )

        val r1 = engine.processUserMessage(convId, "Remember that my primary language is Kotlin", InteractionMode.SEARCH)
        val r2 = engine.processUserMessage(convId, "Who are you?", InteractionMode.CONNECTION)
        val events = engine.processUserMessageStreaming(convId, "Check hardware", InteractionMode.FULL_ACCESS).toList()
        val completed = events.filterIsInstance<StreamingGenerationEvent.Completed>().firstOrNull()

        assertFalse(r1.isOnline)
        assertFalse(r2.isOnline)
        assertNotNull(completed)
        assertFalse(completed!!.result.isOnline)

        val convs = testDb.conversationDao().getAllConversationsList()
        assertEquals(1, convs.size)
        assertEquals("FULL_ACCESS", convs.first().activeMode)

        val messages = testDb.messageDao().getMessagesList(convId)
        assertEquals(6, messages.size)
        assertTrue(messages.all { !it.isOnline })

        val memories = testDb.memoryDao().getAllMemoriesList()
        assertEquals(1, memories.size)
        assertEquals("SEARCH", memories.first().sourceMode)

        val toolLogs = testDb.toolExecutionLogDao().getRecentLogs(10)
        assertTrue(toolLogs.any { it.operatingMode == "CONNECTION" })
        assertTrue(toolLogs.any { it.operatingMode == "FULL_ACCESS" })

        permGate.setMasterInternetPermission(false)
    }

    @Test
    fun `research service runs strictly on-device without simulated web URLs`() = runBlocking {
        val permGate = PermissionGate.getInstance(context)
        permGate.setMasterInternetPermission(true)
        testDb.knowledgeDao().insertKnowledge(
            KnowledgeEntity(
                title = "Self-Contained Core",
                category = "ARCHITECTURE",
                content = "SmolLM2 360M Q4_K_M executes locally on device.",
                tags = "atlas,core"
            )
        )

        val service = ResearchService(
            researchDao = testDb.researchDao(),
            knowledgeDao = testDb.knowledgeDao(),
            permissionGate = permGate,
            memoryDao = testDb.memoryDao()
        )

        val synthesis = service.executeResearch("Self-Contained Core")
        assertFalse("Research must never fake live web execution", synthesis.isLiveWeb)
        assertFalse(synthesis.entity.sourcesJson.contains("wikipedia.org"))
        assertFalse(synthesis.entity.sourcesJson.contains("arxiv.org"))
        assertTrue(synthesis.entity.answer.contains("SmolLM2"))

        permGate.setMasterInternetPermission(false)
    }

    @Test
    fun `personal profile screen is strictly view-only with all 7 sections`() {
        val sampleState = MouseUiState(
            memories = listOf(
                MemoryEntity(
                    id = "mem-a",
                    category = "PERSONAL_FACT",
                    key = "role",
                    content = "Android & Systems Engineer",
                    importance = 5,
                    sourceMode = "SEARCH"
                )
            ),
            knowledgeList = listOf(
                KnowledgeEntity(
                    id = "kn-a",
                    title = "ATLAS Hybrid Storage",
                    category = "ARCHITECTURE",
                    content = "Room + JSON",
                    tags = "room",
                    sourceUri = "attachments/document/spec.md"
                )
            )
        )

        composeRule.setContent {
            MouseTheme {
                PersonalProfileScreen(
                    uiState = sampleState,
                    onOpenChatForUpdate = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("personal_profile_list").assertIsDisplayed()
        composeRule.onNodeWithText("STRICTLY VIEW-ONLY INTELLIGENCE DOSSIER").assertIsDisplayed()
        composeRule.onNodeWithTag("personal_profile_list").performScrollToNode(hasTestTag("profile_section_IDENTITY"))
        composeRule.onNodeWithTag("profile_section_IDENTITY").assertIsDisplayed()
        composeRule.onNodeWithTag("personal_profile_list").performScrollToNode(hasTestTag("profile_section_SKILLS"))
        composeRule.onNodeWithTag("profile_section_SKILLS").assertIsDisplayed()
        composeRule.onNodeWithTag("personal_profile_list").performScrollToNode(hasTestTag("profile_section_TIMELINE"))
        composeRule.onNodeWithTag("profile_section_TIMELINE").assertIsDisplayed()
        composeRule.onNodeWithText("Edit").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Delete").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `chat screen switches modes, displays streaming bubble, and supports stop button`() {
        val messages = listOf(
            MessageEntity(id = "u1", conversationId = "c1", role = "user", content = "Hello ATLAS", timestamp = 100L),
            MessageEntity(id = "a1", conversationId = "c1", role = "assistant", content = "Ready on-device.", timestamp = 200L)
        )
        var currentMode by mutableStateOf(InteractionMode.SEARCH)
        var stopClicked = false

        composeRule.setContent {
            MouseTheme {
                ChatScreen(
                    uiState = MouseUiState(
                        activeConversationId = "c1",
                        interactionMode = currentMode,
                        messages = messages,
                        isGenerating = true,
                        streamingAssistantText = "Streaming local response..."
                    ),
                    onSelectInteractionMode = { currentMode = it },
                    onInputChange = {},
                    onSendMessage = {},
                    onAttachUri = {},
                    onStartVoice = {},
                    onStopVoice = {},
                    onSpeakText = {},
                    onConfirmProfileProposal = {},
                    onDismissProfileProposal = {},
                    onStopGeneration = { stopClicked = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Hello ATLAS").assertIsDisplayed()
        composeRule.onNodeWithTag("streaming_response_bubble").assertIsDisplayed()
        composeRule.onNodeWithTag("stop_generation_button").performClick()
        assertTrue(stopClicked)

        composeRule.onNodeWithTag("chat_mode_status_banner").assert(hasText("Web: ASK", substring = true))

        composeRule.onNodeWithTag("mode_selector_CONNECTION").performClick()
        composeRule.waitForIdle()
        assertEquals(InteractionMode.CONNECTION, currentMode)
        composeRule.onNodeWithTag("chat_mode_status_banner").assert(hasText("MCP/API Net: ASK", substring = true))

        composeRule.onNodeWithTag("mode_selector_FULL_ACCESS").performClick()
        composeRule.waitForIdle()
        assertEquals(InteractionMode.FULL_ACCESS, currentMode)
        composeRule.onNodeWithTag("chat_mode_status_banner").assert(hasText("Remote Net: ASK", substring = true))
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `settings screen embeds atlas core runtime and network privacy controls cleanly`() {
        var loadCalled = false
        var verifyCalled = false
        var masterToggled: Boolean? = null
        var subToggled = false

        composeRule.setContent {
            MouseTheme {
                SettingsScreen(
                    uiState = MouseUiState(
                        builtInModel = ManagedModel(status = ModelRuntimeStatus.READY_STANDBY),
                        permissionState = com.example.security.PermissionState(
                            isInternetEnabled = true,
                            allowOnlineAi = true,
                            allowWebSearch = true,
                            allowResearchAggregation = true
                        )
                    ),
                    onSelectInteractionMode = {},
                    onSetPreference = { _, _, _, _ -> },
                    onLoadCoreModel = { loadCalled = true },
                    onReverifyCoreModel = { verifyCalled = true },
                    onToggleMasterInternet = { masterToggled = it },
                    onToggleSubPermission = { _, _, _ -> subToggled = true },
                    onNavigate = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("atlas_core_settings_card").assertIsDisplayed()
        composeRule.onNodeWithTag("atlas_core_status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("reverify_core_button").performClick()
        composeRule.onNodeWithTag("load_core_button").performClick()
        assertTrue(verifyCalled)
        assertTrue(loadCalled)

        composeRule.onNodeWithTag("settings_network_privacy_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("master_internet_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("sub_online_ai_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("sub_web_search_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("sub_research_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_network_audit_summary").performScrollTo().assertIsDisplayed()
        assertTrue(subToggled)

        composeRule.onNodeWithTag("master_internet_switch").performScrollTo().performClick()
        assertEquals(false, masterToggled)
    }

    @Test
    fun `navigation header atlas logo triggers personal profile route and omits removed drawer routes`() {
        var navigatedTo: MouseScreen? = null

        composeRule.setContent {
            MouseTheme {
                AtlasNavigationContent(
                    uiState = MouseUiState(currentScreen = MouseScreen.CHAT),
                    onNavigate = { navigatedTo = it },
                    onNewConversation = {},
                    onSelectConversation = {},
                    onDeleteConversation = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("new_conversation_button").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("section_knowledge_workspace").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("section_system").performScrollTo().assertIsDisplayed()

        // Obsolete drawer entries must be removed
        composeRule.onNodeWithTag("nav_providers").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_hardware").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_permissions").assertDoesNotExist()

        composeRule.onNodeWithTag("drawer_atlas_logo_profile").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(MouseScreen.PERSONAL_PROFILE, navigatedTo)
    }
}
