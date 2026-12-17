package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.MouseEngine
import com.example.ai.PersonalProfileExtractor
import com.example.ai.StreamingGenerationEvent
import com.example.data.local.AppDatabase
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.AttachmentEntity
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.DeviceRegistryEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.ToolConnectionEntity
import com.example.data.local.entities.ToolExecutionLogEntity
import com.example.data.repository.AtlasDataContainer
import com.example.security.AuthorizedHttpClient
import com.example.security.AuthorizedHttpResult
import com.example.security.AutonomyController
import com.example.security.ChangeApplyOutcome
import com.example.security.ChangeSubmissionOutcome
import com.example.security.CoreGovernanceController
import com.example.security.InternetMode
import com.example.security.KeystoreManager
import com.example.security.NetworkActionType
import com.example.security.NetworkApprovalDecision
import com.example.security.NetworkAuditTracker
import com.example.security.NetworkChannel
import com.example.security.NetworkRequestSpec
import com.example.security.OperatingMode
import com.example.security.PermissionGate
import com.example.security.RequestSource
import com.example.security.RiskLevel
import com.example.security.SensitiveDataInspector
import com.example.service.BackupMetadata
import com.example.service.BackupRestoreService
import com.example.service.DeviceControlService
import com.example.service.ResearchProgressState
import com.example.service.ResearchService
import com.example.service.SanitizedWebSnippet
import com.example.service.WebSearchProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

class MouseViewModel(application: Application) : AndroidViewModel(application) {

    val database = AppDatabase.getInstance(application)
    val dataContainer = AtlasDataContainer(application, database)
    val permissionGate = PermissionGate.getInstance(application)
    val keystoreManager = KeystoreManager(application)
    val autonomyController = AutonomyController.getInstance(application)

    val authorizedHttpClient = AuthorizedHttpClient(permissionGate)
    val mouseEngine = MouseEngine(application, database, permissionGate, keystoreManager)
    val researchService = ResearchService(
        researchDao = database.researchDao(),
        knowledgeDao = database.knowledgeDao(),
        permissionGate = permissionGate,
        memoryDao = database.memoryDao(),
        authorizedHttpClient = authorizedHttpClient,
        localProvider = mouseEngine.localProvider
    )
    val deviceControlService = DeviceControlService(application, database.securityDao(), autonomyController)
    val backupRestoreService = BackupRestoreService(database)
    val coreGovernanceController = CoreGovernanceController(
        database = database,
        keystoreManager = keystoreManager,
        permissionGate = permissionGate,
        autonomyController = autonomyController,
        localRuntime = mouseEngine.localProvider.runtime
    )

    private val _uiState = MutableStateFlow(MouseUiState())
    val uiState: StateFlow<MouseUiState> = _uiState.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var activeGenerationJob: Job? = null
    private var activeResearchJob: Job? = null
    private var activeMessagesJob: Job? = null
    private var observedConversationId: String? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                AppDatabase.syncLegacyPreferencesToRoom(application, database)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("MouseViewModel", "Legacy preference sync failed: ${t.message}", t)
            }

            try {
                coreGovernanceController.initialize()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e("MouseViewModel", "Core Governance initialization failed: ${t.message}", t)
                showToast("Core Governance alert: ${t.localizedMessage ?: t.javaClass.simpleName}")
            }

            try {
                val autoLoadPref = dataContainer.auditAndPreferences
                    .getPreference("auto_load_core_model")?.prefValue != "false"
                _uiState.update { it.copy(autoLoadCoreModel = autoLoadPref) }

                // Auto-provision and load built-in ATLAS Core GGUF model on real devices/emulators
                if (!Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                    val modelManager = mouseEngine.localProvider.modelManager
                    if (autoLoadPref && modelManager.hasLoadableModelSource() && modelManager.runtime.isNativeAbiSupported()) {
                        val (compatOk, _) = modelManager.checkHardwareCompatibility()
                        val (_, _, preferredCtx) = readAiModelInferenceConfig()
                        if (compatOk) {
                            modelManager.loadBuiltInModel(preferredContextSize = preferredCtx)
                        } else {
                            modelManager.ensureModelProvisioned(verifyHash = true)
                        }
                    } else {
                        modelManager.recheckModelAvailability()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e("MouseViewModel", "ATLAS Core startup failed: ${t.message}", t)
                showToast("ATLAS Core startup error: ${t.localizedMessage ?: t.javaClass.simpleName}")
            }
        }

        // Init TTS
        try {
            textToSpeech = TextToSpeech(application) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    textToSpeech?.language = Locale.US
                }
            }
        } catch (_: Exception) {
        }

        // Observe permission state (ASK / AUTOMATIC / OFFLINE_ONLY) and pending pre-flight requests
        viewModelScope.launch {
            permissionGate.state.collectLatest { pState ->
                _uiState.update { it.copy(permissionState = pState) }
            }
        }
        viewModelScope.launch {
            permissionGate.pendingRequest.collectLatest { pending ->
                _uiState.update { it.copy(pendingNetworkRequest = pending) }
            }
        }

        // Observe operating mode & pending actions
        viewModelScope.launch {
            autonomyController.mode.collectLatest { mode ->
                _uiState.update { it.copy(operatingMode = mode) }
            }
        }
        viewModelScope.launch {
            autonomyController.pendingAction.collectLatest { action ->
                _uiState.update { it.copy(pendingAction = action) }
            }
        }

        // Observe conversations
        viewModelScope.launch {
            database.conversationDao().getAllConversations().collectLatest { convs ->
                if (convs.isEmpty()) {
                    AppDatabase.awaitInitialSeed()
                    val countAfterSeed = withContext(Dispatchers.IO) {
                        database.conversationDao().countConversations()
                    }
                    if (countAfterSeed == 0) {
                        val fallbackId = UUID.randomUUID().toString()
                        withContext(Dispatchers.IO) {
                            database.conversationDao().insertConversation(
                                ConversationEntity(
                                    id = fallbackId,
                                    title = "Session ${System.currentTimeMillis() % 10000}"
                                )
                            )
                        }
                    }
                    return@collectLatest
                }

                var newlyActiveId = ""
                _uiState.update { current ->
                    val activeId = if (current.activeConversationId.isNotBlank() && convs.any { it.id == current.activeConversationId }) {
                        current.activeConversationId
                    } else {
                        convs.first().id
                    }
                    newlyActiveId = activeId
                    current.copy(conversations = convs, activeConversationId = activeId)
                }
                observeActiveMessages(forceRestart = false, targetConversationId = newlyActiveId)
            }
        }

        // Observe memories, knowledge, research, audit logs
        viewModelScope.launch {
            database.memoryDao().getAllMemories().collectLatest { mems ->
                _uiState.update { it.copy(memories = mems) }
            }
        }
        viewModelScope.launch {
            database.knowledgeDao().getAllKnowledge().collectLatest { list ->
                _uiState.update { it.copy(knowledgeList = list) }
            }
        }
        viewModelScope.launch {
            database.researchDao().getAllResearch().collectLatest { res ->
                _uiState.update { it.copy(researchList = res) }
            }
        }
        viewModelScope.launch {
            dataContainer.auditAndPreferences.observeAuditLogs().collectLatest { logs ->
                _uiState.update { it.copy(auditLogs = logs) }
            }
        }

        // Observe Connections, Tool Logs, Devices, Attachments, Backup History & Preferences
        viewModelScope.launch {
            dataContainer.connections.observeConnections().collectLatest { list ->
                _uiState.update { it.copy(connections = list) }
            }
        }
        viewModelScope.launch {
            dataContainer.connections.observeExecutionLogs().collectLatest { logs ->
                _uiState.update { it.copy(toolExecutionLogs = logs) }
            }
        }
        viewModelScope.launch {
            dataContainer.devices.observeDevices().collectLatest { devices ->
                _uiState.update { it.copy(registeredDevices = devices) }
            }
        }
        viewModelScope.launch {
            database.attachmentDao().getAllAttachments().collectLatest { files ->
                _uiState.update { it.copy(attachments = files) }
            }
        }
        viewModelScope.launch {
            dataContainer.auditAndPreferences.observeBackupHistory().collectLatest { history ->
                _uiState.update { it.copy(backupHistory = history) }
            }
        }
        viewModelScope.launch {
            dataContainer.auditAndPreferences.observePreferences().collectLatest { prefs ->
                val savedModeName = prefs.firstOrNull { it.prefKey == "active_interaction_mode" }?.prefValue
                val restoredMode = savedModeName?.let { name ->
                    InteractionMode.entries.firstOrNull { it.name == name }
                }
                val autoLoadPref = prefs.firstOrNull { it.prefKey == "auto_load_core_model" }?.prefValue != "false"
                _uiState.update { current ->
                    current.copy(
                        appPreferences = prefs,
                        interactionMode = restoredMode ?: current.interactionMode,
                        autoLoadCoreModel = autoLoadPref
                    )
                }
            }
        }

        // Observe built-in ATLAS Core GGUF model state
        viewModelScope.launch {
            mouseEngine.localProvider.modelManager.builtInModelState.collectLatest { model ->
                _uiState.update {
                    it.copy(
                        builtInModel = model,
                        activeModelMetrics = mouseEngine.localProvider.runtime.lastMetrics
                    )
                }
            }
        }

        // Observe network audit tracker events
        viewModelScope.launch {
            NetworkAuditTracker.events.collectLatest { events ->
                _uiState.update { it.copy(networkAuditEvents = events) }
            }
        }

        // Observe Stage G Hard Core & Soft Core governance snapshot
        viewModelScope.launch {
            coreGovernanceController.snapshot.collectLatest { govSnapshot ->
                _uiState.update { it.copy(coreGovernance = govSnapshot) }
            }
        }

        refreshHardwareAndTelemetry()
    }

    private fun observeActiveMessages(
        forceRestart: Boolean = true,
        targetConversationId: String = _uiState.value.activeConversationId
    ) {
        val activeId = targetConversationId.ifBlank { _uiState.value.activeConversationId }
        if (activeId.isBlank()) return
        if (!forceRestart && observedConversationId == activeId && activeMessagesJob?.isActive == true) {
            return
        }
        observedConversationId = activeId
        activeMessagesJob?.cancel()
        activeMessagesJob = viewModelScope.launch {
            database.messageDao().getMessagesForConversation(activeId).collectLatest { msgs ->
                if (_uiState.value.activeConversationId == activeId) {
                    _uiState.update { it.copy(messages = msgs) }
                }
            }
        }
    }

    fun navigateTo(screen: MouseScreen) {
        _uiState.update { it.copy(currentScreen = screen) }
    }

    fun setInputText(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun startNewConversation() {
        val newId = UUID.randomUUID().toString()
        viewModelScope.launch(Dispatchers.IO) {
            database.conversationDao().insertConversation(
                ConversationEntity(
                    id = newId,
                    title = "Conversation ${System.currentTimeMillis() % 10000}"
                )
            )
            _uiState.update {
                it.copy(
                    activeConversationId = newId,
                    messages = emptyList(),
                    streamingAssistantText = null,
                    currentScreen = MouseScreen.CHAT
                )
            }
            observeActiveMessages(forceRestart = true, targetConversationId = newId)
        }
    }

    fun switchConversation(conversationId: String) {
        _uiState.update {
            it.copy(
                activeConversationId = conversationId,
                streamingAssistantText = null,
                currentScreen = MouseScreen.CHAT
            )
        }
        observeActiveMessages(forceRestart = true, targetConversationId = conversationId)
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            database.conversationDao().deleteConversation(id)
            database.messageDao().deleteMessagesForConversation(id)
        }
    }

    fun setInteractionMode(mode: InteractionMode) {
        _uiState.update { it.copy(interactionMode = mode) }
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.auditAndPreferences.setPreference(
                AppPreferenceEntity(
                    prefKey = "active_interaction_mode",
                    prefValue = mode.name,
                    valueType = "STRING",
                    scope = "UI"
                )
            )
        }
    }

    fun sendMessage() {
        if (permissionGate.isEmergencyStopped() || _uiState.value.coreGovernance.emergencyStop.isEngaged) {
            showToast("Blocked by ATLAS Emergency Stop. Release Emergency Stop in Core Governance first.")
            return
        }
        val text = _uiState.value.inputText.trim()
        if (text.isBlank() || _uiState.value.isGenerating) return

        val existingConvId = _uiState.value.activeConversationId
        val needsCreation = existingConvId.isBlank()
        val convId = if (needsCreation) UUID.randomUUID().toString() else existingConvId
        val activeMode = _uiState.value.interactionMode
        val proposal = PersonalProfileExtractor.detectProfileProposal(text)

        _uiState.update {
            it.copy(
                activeConversationId = convId,
                inputText = "",
                isGenerating = true,
                streamingAssistantText = "",
                pendingProfileProposal = proposal ?: it.pendingProfileProposal
            )
        }
        if (needsCreation) {
            observeActiveMessages(forceRestart = true, targetConversationId = convId)
        }

        activeGenerationJob = viewModelScope.launch {
            try {
                if (needsCreation) {
                    withContext(Dispatchers.IO) {
                        database.conversationDao().insertConversation(
                            ConversationEntity(
                                id = convId,
                                title = "Session ${System.currentTimeMillis() % 10000}"
                            )
                        )
                    }
                }
                val explicitWebCue = ResearchService.hasExplicitWebOrUrlCue(text)
                val shouldCheckWeb = activeMode == InteractionMode.SEARCH &&
                    (_uiState.value.liveWebResearchEnabled || explicitWebCue)

                var externalContext = ""
                var externalSources = emptyList<String>()
                var usedLiveWeb = false

                if (shouldCheckWeb) {
                    val cleanQuery = text
                        .replaceFirst(Regex("(?i)^(web search|search web|look up online|fetch url)\\s*:?\\s*"), "")
                        .ifBlank { text }
                    val webSynthesis = researchService.executeResearch(
                        query = cleanQuery,
                        includeLiveWeb = true,
                        interactionMode = "SEARCH",
                        skipWebIfLocalSufficient = !explicitWebCue,
                        onProgress = { progress ->
                            _uiState.update { it.copy(researchStatus = progress) }
                        }
                    )
                    usedLiveWeb = webSynthesis.isLiveWeb
                    if (webSynthesis.isLiveWeb) {
                        val snippets = webSynthesis.retrievedSources
                            .filter { it.status == "RETRIEVED" }
                            .map { SanitizedWebSnippet(it.title, it.url, it.excerpt, it.retrievedAt) }
                        externalContext = buildString {
                            append(ResearchService.wrapUntrustedExternalContent(snippets))
                            webSynthesis.statusNote?.let { append("\nStatus Note: $it") }
                        }
                        externalSources = webSynthesis.retrievedSources
                            .filter { it.status == "RETRIEVED" }
                            .map { "${it.url} (retrieved ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(java.util.Date(it.retrievedAt))})" }
                    } else if (webSynthesis.webRetrievalStatus != "LOCAL_SUFFICIENT") {
                        externalContext = "[Live Web Research Outcome: ${webSynthesis.webRetrievalStatus}. ${webSynthesis.statusNote ?: "Synthesize using local archives only and state clearly that live web data was unavailable."}]"
                    }
                }

                val (maxTokens, temperature, contextSize) = readAiModelInferenceConfig()
                mouseEngine.processUserMessageStreaming(
                    conversationId = convId,
                    userText = text,
                    interactionMode = activeMode,
                    externalResearchContext = externalContext,
                    externalSources = externalSources,
                    usedLiveWeb = usedLiveWeb,
                    maxTokens = maxTokens,
                    temperature = temperature,
                    contextSize = contextSize
                ).collect { event ->
                    when (event) {
                        is StreamingGenerationEvent.Token -> {
                            _uiState.update { it.copy(streamingAssistantText = event.accumulatedText) }
                        }
                        is StreamingGenerationEvent.Completed -> {
                            _uiState.update {
                                it.copy(
                                    streamingAssistantText = null,
                                    activeModelMetrics = mouseEngine.localProvider.runtime.lastMetrics
                                )
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        researchStatus = it.researchStatus.copy(
                            isRunning = false,
                            isAwaitingApproval = false,
                            stageLabel = "Research cancelled",
                            statusMessage = "Live research was cancelled by user."
                        )
                    )
                }
            } catch (e: Exception) {
                showToast("Error processing message: ${e.localizedMessage}")
            } finally {
                _uiState.update { it.copy(isGenerating = false, streamingAssistantText = null) }
            }
        }
    }

    fun cancelGeneration() {
        mouseEngine.cancelActiveGeneration()
        // If native runtime is actively generating, let cooperative cancellation flush partial output cleanly;
        // otherwise cancel the orchestration coroutine (e.g., during pre-inference web research).
        if (!mouseEngine.localProvider.runtime.isActivelyGenerating) {
            activeGenerationJob?.cancel()
        }
        showToast("Stopping ATLAS Core generation...")
    }

    fun setLiveWebResearchEnabled(enabled: Boolean) {
        _uiState.update { it.copy(liveWebResearchEnabled = enabled) }
    }

    fun setSearchProviderType(type: WebSearchProviderType) {
        researchService.activeSearchProviderType = type
        _uiState.update { it.copy(searchProviderType = type) }
    }

    fun cancelActiveResearch() {
        activeResearchJob?.cancel()
        activeGenerationJob?.cancel()
        _uiState.value.pendingNetworkRequest?.let { pending ->
            permissionGate.resolvePendingRequest(pending.spec.requestId, NetworkApprovalDecision.CANCELLED)
        }
        _uiState.update {
            it.copy(
                isGenerating = false,
                researchStatus = it.researchStatus.copy(
                    isRunning = false,
                    isAwaitingApproval = false,
                    stageLabel = "Cancelled",
                    errorMessage = "Research cancelled by user."
                )
            )
        }
        showToast("Research cancelled.")
    }

    fun confirmProfileProposal() {
        val proposal = _uiState.value.pendingProfileProposal ?: return
        val modeName = _uiState.value.interactionMode.name
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.knowledge.saveMemory(
                MemoryEntity(
                    category = proposal.category,
                    key = proposal.key,
                    content = proposal.content,
                    importance = 5,
                    sourceMode = modeName
                )
            )
            _uiState.update { it.copy(pendingProfileProposal = null) }
            showToast("Confirmed and added to your Personal Knowledge Profile.")
        }
    }

    fun dismissProfileProposal() {
        _uiState.update { it.copy(pendingProfileProposal = null) }
    }

    fun setInternetMode(mode: InternetMode) {
        permissionGate.setInternetMode(mode)
        val msg = when (mode) {
            InternetMode.ASK -> "Network Policy: ASK (prompts before every external web, MCP, or REST call)."
            InternetMode.AUTOMATIC -> "Network Policy: AUTOMATIC for non-sensitive GETs (sensitive transfers still ask)."
            InternetMode.OFFLINE_ONLY -> "Network Policy: OFFLINE ONLY. Strict air-gapped isolation enforced."
        }
        showToast(msg)
    }

    fun resolveNetworkRequest(requestId: String, decision: NetworkApprovalDecision) {
        permissionGate.resolvePendingRequest(requestId, decision)
    }

    fun toggleMasterInternetPermission(enabled: Boolean) {
        setInternetMode(if (enabled) InternetMode.AUTOMATIC else InternetMode.OFFLINE_ONLY)
    }

    fun setSubPermission(onlineAi: Boolean? = null, webSearch: Boolean? = null, research: Boolean? = null) {
        permissionGate.setSubPermission(onlineAi, webSearch, research)
    }

    fun setOperatingMode(mode: OperatingMode) {
        autonomyController.setOperatingMode(mode)
        showToast("Operating mode set to: ${mode.name}")
    }

    private fun readAiModelInferenceConfig(): Triple<Int, Float, Int> {
        val manifest = (coreGovernanceController.snapshot.value.manifests.ifEmpty {
            _uiState.value.coreGovernance.manifests
        }).firstOrNull { it.componentId == "sc_ai_model_config" }

        if (manifest == null || manifest.integrityStatus == com.example.security.IntegrityStatus.TAMPERED_OR_INVALID) {
            return Triple(256, 0.7f, com.example.ai.runtime.LocalGgufRuntime.DEFAULT_CONTEXT_SIZE)
        }
        return try {
            val json = org.json.JSONObject(manifest.configSnapshotJson)
            val maxTok = json.optInt("maxTokens", 256).coerceIn(32, 1024)
            val temp = json.optDouble("temperature", 0.7).toFloat().coerceIn(0.0f, 1.5f)
            val ctx = json.optInt(
                "contextSize",
                com.example.ai.runtime.LocalGgufRuntime.DEFAULT_CONTEXT_SIZE
            ).coerceIn(
                com.example.ai.runtime.LocalGgufRuntime.MIN_CONTEXT_SIZE,
                com.example.ai.runtime.LocalGgufRuntime.MAX_CONTEXT_SIZE
            )
            Triple(maxTok, temp, ctx)
        } catch (_: Exception) {
            Triple(256, 0.7f, com.example.ai.runtime.LocalGgufRuntime.DEFAULT_CONTEXT_SIZE)
        }
    }

    // Built-In ATLAS Core Model Lifecycle (Settings -> ATLAS Core)
    fun loadBuiltInCoreModel() {
        if (permissionGate.isEmergencyStopped() || _uiState.value.coreGovernance.emergencyStop.isEngaged) {
            showToast("Blocked by ATLAS Emergency Stop. Release Emergency Stop in Core Governance first.")
            return
        }
        viewModelScope.launch {
            showToast("Preparing and verifying built-in ATLAS Core model...")
            val (_, _, preferredCtx) = readAiModelInferenceConfig()
            val manager = mouseEngine.localProvider.modelManager
            val res = manager.loadBuiltInModel(preferredContextSize = preferredCtx)
            if (res.success && manager.runtime.isModelLoaded) {
                showToast("ATLAS Core neural runtime active (${res.loadTimeMs}ms, +${res.memoryUsedMb}MB RAM)")
            } else {
                val err = res.errorMessage
                    ?: manager.builtInModelState.value.lastError
                    ?: "Built-in GGUF model could not be loaded."
                showToast("Load failed: $err")
            }
        }
    }

    fun unloadBuiltInCoreModel() {
        mouseEngine.localProvider.modelManager.unloadActiveModel()
        showToast("ATLAS Core model unloaded from RAM.")
    }

    fun recheckBuiltInCoreModel() {
        viewModelScope.launch {
            val state = mouseEngine.localProvider.modelManager.recheckModelAvailability()
            val msg = when {
                state.status == com.example.ai.runtime.ModelRuntimeStatus.LOADED_ACTIVE ->
                    "ATLAS Core active (${state.diagnosticCategory.label})."
                state.status == com.example.ai.runtime.ModelRuntimeStatus.READY_STANDBY ->
                    "Model detected (${state.diagnosticCategory.label}) via ${state.deliveryMethod?.label ?: "APK/PAD"}."
                else ->
                    "${state.diagnosticCategory.label}: ${state.lastError ?: state.sourceDetail ?: "Unavailable"}"
            }
            showToast(msg)
        }
    }

    fun reverifyBuiltInCoreModel() {
        viewModelScope.launch {
            val manager = mouseEngine.localProvider.modelManager
            val file = manager.ensureModelProvisioned(verifyHash = true)
            val state = manager.builtInModelState.value
            val verified = state.isChecksumVerified == true
            val msg = when {
                file != null && verified -> "Built-in GGUF verified (size + GGUF v${state.ggufVersion ?: 3} + SHA-256)."
                state.status == com.example.ai.runtime.ModelRuntimeStatus.ERROR ->
                    "Verification failed: ${state.lastError ?: "Corrupt or mismatched GGUF"}"
                state.status == com.example.ai.runtime.ModelRuntimeStatus.UNAVAILABLE_DEGRADED ->
                    "Weights unavailable: ${state.lastError ?: "No GGUF package found"}"
                else -> "Integrity check: ${state.lastError ?: "Check ATLAS Core status"}"
            }
            showToast(msg)
        }
    }

    fun toggleAutoLoadCoreModel(enabled: Boolean) {
        setAppPreference("auto_load_core_model", enabled.toString(), "BOOLEAN", "CORE")
    }

    // Memories
    fun addMemory(category: String, key: String, content: String, importance: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            database.memoryDao().insertMemory(
                MemoryEntity(
                    category = category,
                    key = key.trim(),
                    content = content.trim(),
                    importance = importance
                )
            )
            showToast("Saved to Personal Memory Vault")
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            database.memoryDao().deleteMemory(id)
            showToast("Memory deleted from vault")
        }
    }

    // Knowledge
    fun addKnowledge(title: String, category: String, content: String, tags: String) {
        viewModelScope.launch(Dispatchers.IO) {
            database.knowledgeDao().insertKnowledge(
                KnowledgeEntity(
                    title = title.trim(),
                    category = category.trim(),
                    content = content.trim(),
                    tags = tags.trim()
                )
            )
            showToast("Knowledge Card added")
        }
    }

    fun deleteKnowledge(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            database.knowledgeDao().deleteKnowledge(id)
            showToast("Knowledge Card removed")
        }
    }

    // Local or ASK-gated Live Web Research
    fun conductResearch(query: String, includeLiveWeb: Boolean = _uiState.value.liveWebResearchEnabled) {
        if (permissionGate.isEmergencyStopped() || _uiState.value.coreGovernance.emergencyStop.isEngaged) {
            showToast("Blocked by ATLAS Emergency Stop. Release Emergency Stop in Core Governance first.")
            return
        }
        if (query.isBlank()) return
        activeResearchJob?.cancel()
        activeResearchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGenerating = true,
                    researchStatus = ResearchProgressState(
                        isRunning = true,
                        stageLabel = "Starting research..."
                    )
                )
            }
            try {
                val res = researchService.executeResearch(
                    query = query,
                    includeLiveWeb = includeLiveWeb,
                    interactionMode = _uiState.value.interactionMode.name,
                    skipWebIfLocalSufficient = false,
                    onProgress = { progress ->
                        _uiState.update { it.copy(researchStatus = progress) }
                    }
                )
                val msg = when {
                    res.isLiveWeb -> "Live web + local research complete (${res.sourceCount} source(s))"
                    includeLiveWeb -> "Local archive synthesis (${res.webRetrievalStatus})"
                    else -> "Local archive research complete (${res.sourceCount} source(s))"
                }
                showToast(msg)
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        researchStatus = it.researchStatus.copy(
                            isRunning = false,
                            isAwaitingApproval = false,
                            stageLabel = "Cancelled",
                            errorMessage = "Research was cancelled."
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        researchStatus = it.researchStatus.copy(
                            isRunning = false,
                            isAwaitingApproval = false,
                            stageLabel = "Error",
                            errorMessage = e.localizedMessage ?: "Research failed"
                        )
                    )
                }
                showToast("Research failed: ${e.localizedMessage}")
            } finally {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        researchStatus = it.researchStatus.copy(isRunning = false, isAwaitingApproval = false)
                    )
                }
            }
        }
    }

    fun toggleResearchVerification(id: String, currentStatus: String) {
        viewModelScope.launch {
            researchService.toggleVerification(id, currentStatus)
        }
    }

    // Hardware & Telemetry
    fun refreshHardwareAndTelemetry() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                mouseEngine.localProvider.modelManager.recheckModelAvailability()
                val audit = mouseEngine.localProvider.auditHardware()
                val telemetry = deviceControlService.getTelemetry()
                _uiState.update { it.copy(hardwareAudit = audit, telemetry = telemetry) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("MouseViewModel", "Hardware/telemetry refresh failed: ${t.message}", t)
            }
        }
    }

    // Device actions
    fun launchSettings() {
        viewModelScope.launch {
            deviceControlService.launchSystemSettings()
        }
    }

    fun launchWirelessSettings() {
        viewModelScope.launch {
            deviceControlService.launchWirelessSettings()
        }
    }

    fun confirmPendingAction() {
        val action = _uiState.value.pendingAction ?: return
        viewModelScope.launch {
            action.onConfirm()
            autonomyController.clearPendingAction()
        }
    }

    fun cancelPendingAction() {
        val action = _uiState.value.pendingAction ?: return
        viewModelScope.launch {
            action.onCancel()
            autonomyController.clearPendingAction()
        }
    }

    // TTS
    fun speakText(text: String) {
        textToSpeech?.speak(text.take(400), TextToSpeech.QUEUE_FLUSH, null, "ATLAS_SPEECH")
    }

    fun stopSpeaking() {
        textToSpeech?.stop()
    }

    // Voice recognition
    fun startVoiceInput() {
        val app = getApplication<Application>()
        if (SpeechRecognizer.isRecognitionAvailable(app)) {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(app).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            _uiState.update { it.copy(isListeningVoice = true) }
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            _uiState.update { it.copy(isListeningVoice = false) }
                        }
                        override fun onError(error: Int) {
                            _uiState.update { it.copy(isListeningVoice = false) }
                            showToast("Voice input ended.")
                        }
                        override fun onResults(results: Bundle?) {
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val spokenText = matches?.firstOrNull() ?: ""
                            _uiState.update { it.copy(isListeningVoice = false, inputText = spokenText) }
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                showToast("Voice input not available: ${e.localizedMessage}")
            }
        } else {
            showToast("Speech recognition is not available on this device.")
        }
    }

    fun stopVoiceInput() {
        speechRecognizer?.stopListening()
        _uiState.update { it.copy(isListeningVoice = false) }
    }

    // Backup & Restore
    suspend fun exportBackupJson(): String {
        return backupRestoreService.createBackupJson()
    }

    suspend fun exportActiveConversationBackupJson(): String {
        val activeId = _uiState.value.activeConversationId
            .ifBlank { database.conversationDao().getAllConversationsList().firstOrNull()?.id.orEmpty() }
        require(activeId.isNotBlank()) { "No active conversation available to back up." }
        return backupRestoreService.createConversationBackupJson(activeId)
    }

    fun suggestedActiveConversationBackupFileName(): String {
        return BackupRestoreService.suggestedConversationBackupFileName()
    }

    suspend fun checkSafUriHasExistingContent(uri: Uri): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        try {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        val size = cursor.getLong(idx)
                        if (size > 0L) return@withContext true
                    }
                }
            }
            resolver.openInputStream(uri)?.use { stream ->
                val firstByte = stream.read()
                if (firstByte != -1) return@withContext true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    suspend fun writeTextToSafUri(uri: Uri, content: String): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            val resolver = getApplication<Application>().contentResolver
            val stream = resolver.openOutputStream(uri, "wt")
                ?: resolver.openOutputStream(uri)
                ?: return@withContext false
            stream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(content)
                writer.flush()
            }
            true
        } catch (e: Exception) {
            showToast("Failed to save JSON file: ${e.localizedMessage}")
            false
        }
    }

    suspend fun readTextFromSafUri(uri: Uri): String? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            val resolver = getApplication<Application>().contentResolver
            resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } catch (e: Exception) {
            showToast("Failed to read JSON file: ${e.localizedMessage}")
            null
        }
    }

    suspend fun inspectBackupJson(json: String): BackupMetadata? {
        return backupRestoreService.inspectBackup(json)
    }

    suspend fun restoreBackup(json: String, clearExisting: Boolean): Boolean {
        val success = backupRestoreService.restoreFromJson(json, clearExisting)
        if (success) {
            showToast("Backup restored successfully")
            refreshHardwareAndTelemetry()
        } else {
            showToast("Restore failed: invalid schema or checksum mismatch")
        }
        return success
    }

    // Connections & Tool Registry (MCP / REST API / Custom Tools)
    fun saveConnection(
        name: String,
        connectionType: String,
        target: String,
        authType: String = "NONE",
        capabilitiesJson: String = "[]",
        requiresConfirmation: Boolean = true
    ) {
        if (name.isBlank() || target.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val entity = ToolConnectionEntity(
                name = name.trim(),
                connectionType = connectionType,
                baseUrlOrTarget = target.trim(),
                authType = authType,
                capabilitiesJson = capabilitiesJson,
                isEnabled = true,
                requiresConfirmation = requiresConfirmation,
                status = "CONFIGURED"
            )
            dataContainer.connections.upsertConnection(entity)
            showToast("Connection '${entity.name}' saved to registry.")
        }
    }

    fun toggleConnectionEnabled(connection: ToolConnectionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.connections.upsertConnection(
                connection.copy(
                    isEnabled = !connection.isEnabled,
                    status = if (!connection.isEnabled) "CONFIGURED" else "DISABLED",
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteConnection(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.connections.deleteConnection(id)
            showToast("Connection removed.")
        }
    }

    fun testConnectionEndpoint(connection: ToolConnectionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val target = connection.baseUrlOrTarget.trim()
            val isHttp = PermissionGate.isValidHttpUrl(target)

            if (!isHttp) {
                val msg = "Non-HTTP target ($target) saved as local configuration; no active OS transport bound on Android."
                dataContainer.connections.logExecution(
                    ToolExecutionLogEntity(
                        connectionId = connection.id,
                        toolName = connection.name,
                        operatingMode = _uiState.value.interactionMode.name,
                        requestSummary = "Validate ${connection.connectionType}: $target",
                        responseSummary = msg,
                        status = "BLOCKED",
                        requiresConfirmation = false,
                        wasConfirmedByUser = true
                    )
                )
                _uiState.update { it.copy(lastToolTestResult = msg) }
                showToast(msg)
                return@launch
            }

            val channel = if (connection.connectionType.startsWith("MCP")) {
                NetworkChannel.MCP_BRIDGE
            } else {
                NetworkChannel.API_CHANNEL
            }
            val (isSensitive, sensitiveReasons) = SensitiveDataInspector.evaluate(
                url = target,
                httpMethod = "GET",
                authType = connection.authType
            )

            val spec = NetworkRequestSpec(
                featureCaller = "ConnectionsTest",
                interactionMode = _uiState.value.interactionMode.name,
                purpose = "Probe ${connection.connectionType} endpoint '${connection.name}'",
                url = target,
                httpMethod = "GET",
                actionType = NetworkActionType.READ,
                dataSentSummary = if (isSensitive) {
                    "HTTP GET probe with ${connection.authType} authentication credentials"
                } else {
                    "HTTP GET reachability probe (no body or personal data)"
                },
                containsSensitiveData = isSensitive,
                sensitiveDataReasons = sensitiveReasons,
                channel = channel
            )

            val result = authorizedHttpClient.execute(spec) { builder ->
                val credId = connection.credentialKeyId
                if (!connection.authType.equals("NONE", ignoreCase = true) && !credId.isNullOrBlank()) {
                    val token = keystoreManager.getApiKey(credId)
                    if (token.isNotBlank()) {
                        if (connection.authType == "API_KEY_HEADER") {
                            builder.addHeader("X-API-Key", token)
                        } else {
                            builder.addHeader("Authorization", "Bearer $token")
                        }
                    }
                }
            }

            val safeTarget = NetworkAuditTracker.sanitizeDestination(target)
            when (result) {
                is AuthorizedHttpResult.Success -> {
                    val summary = "HTTP ${result.code} ${result.message} (${result.durationMs}ms, ${result.bytesTransferred}B)"
                    dataContainer.connections.upsertConnection(
                        connection.copy(
                            status = "CONNECTED",
                            lastHealthCheckAt = System.currentTimeMillis(),
                            lastError = null,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    dataContainer.connections.logExecution(
                        ToolExecutionLogEntity(
                            connectionId = connection.id,
                            toolName = connection.name,
                            operatingMode = _uiState.value.interactionMode.name,
                            requestSummary = "GET $safeTarget",
                            responseSummary = summary,
                            status = "SUCCESS",
                            durationMs = result.durationMs,
                            requiresConfirmation = permissionGate.getInternetMode() == InternetMode.ASK || isSensitive,
                            wasConfirmedByUser = true
                        )
                    )
                    _uiState.update { it.copy(lastToolTestResult = "${connection.name}: $summary") }
                    showToast(summary)
                }
                is AuthorizedHttpResult.HttpFailure -> {
                    val summary = "${result.message} (${result.durationMs}ms)"
                    dataContainer.connections.upsertConnection(
                        connection.copy(
                            status = "HTTP_${result.code}",
                            lastHealthCheckAt = System.currentTimeMillis(),
                            lastError = summary,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    dataContainer.connections.logExecution(
                        ToolExecutionLogEntity(
                            connectionId = connection.id,
                            toolName = connection.name,
                            operatingMode = _uiState.value.interactionMode.name,
                            requestSummary = "GET $safeTarget",
                            responseSummary = summary,
                            status = "FAILED",
                            durationMs = result.durationMs,
                            requiresConfirmation = permissionGate.getInternetMode() == InternetMode.ASK || isSensitive,
                            wasConfirmedByUser = true
                        )
                    )
                    _uiState.update { it.copy(lastToolTestResult = "${connection.name}: $summary") }
                    showToast(summary)
                }
                is AuthorizedHttpResult.BlockedOrCancelled -> {
                    val logStatus = if (result.decisionLabel.contains("CANCEL")) "CANCELLED" else "BLOCKED"
                    dataContainer.connections.upsertConnection(
                        connection.copy(
                            status = if (result.decisionLabel == "BLOCKED_OFFLINE") "BLOCKED_OFFLINE" else "CONFIGURED",
                            lastHealthCheckAt = System.currentTimeMillis(),
                            lastError = result.reason,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    dataContainer.connections.logExecution(
                        ToolExecutionLogEntity(
                            connectionId = connection.id,
                            toolName = connection.name,
                            operatingMode = _uiState.value.interactionMode.name,
                            requestSummary = "GET $safeTarget",
                            responseSummary = result.reason,
                            status = logStatus,
                            requiresConfirmation = true,
                            wasConfirmedByUser = false
                        )
                    )
                    _uiState.update { it.copy(lastToolTestResult = "${connection.name}: ${result.reason}") }
                    showToast(result.reason)
                }
                is AuthorizedHttpResult.TransportError -> {
                    val err = "Reachability check failed: ${result.reason}"
                    dataContainer.connections.upsertConnection(
                        connection.copy(
                            status = "UNREACHABLE",
                            lastHealthCheckAt = System.currentTimeMillis(),
                            lastError = err,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    dataContainer.connections.logExecution(
                        ToolExecutionLogEntity(
                            connectionId = connection.id,
                            toolName = connection.name,
                            operatingMode = _uiState.value.interactionMode.name,
                            requestSummary = "GET $safeTarget",
                            responseSummary = err,
                            status = "FAILED",
                            durationMs = result.durationMs,
                            requiresConfirmation = permissionGate.getInternetMode() == InternetMode.ASK || isSensitive,
                            wasConfirmedByUser = true
                        )
                    )
                    _uiState.update { it.copy(lastToolTestResult = "${connection.name}: $err") }
                    showToast(err)
                }
            }
        }
    }

    // Device Control & Registry
    fun registerCurrentAndroidDevice() {
        saveDevice(
            name = "${Build.MANUFACTURER} ${Build.MODEL}",
            platform = "ANDROID",
            role = "LOCAL_CLIENT",
            transportType = "MANUAL",
            endpointAddress = "local://android-device",
            capabilitiesJson = "[\"VOICE\",\"LOCAL_GGUF\",\"CAMERA_PICKER\",\"APP_NAVIGATION\"]",
            trustStatus = "TRUSTED"
        )
    }

    fun saveDevice(
        name: String,
        platform: String,
        role: String,
        transportType: String = "MANUAL",
        endpointAddress: String? = null,
        capabilitiesJson: String = "[]",
        trustStatus: String = "PENDING"
    ) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.devices.upsertDevice(
                DeviceRegistryEntity(
                    deviceName = name.trim(),
                    platform = platform,
                    role = role,
                    transportType = transportType,
                    endpointAddress = endpointAddress?.trim()?.ifBlank { null },
                    trustStatus = trustStatus,
                    capabilitiesJson = capabilitiesJson,
                    lastSeenAt = System.currentTimeMillis()
                )
            )
            showToast("Device '$name' registered.")
        }
    }

    fun toggleDeviceTrust(device: DeviceRegistryEntity) {
        val nextTrust = if (device.trustStatus == "TRUSTED") "REVOKED" else "TRUSTED"
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.devices.upsertDevice(
                device.copy(trustStatus = nextTrust, updatedAt = System.currentTimeMillis())
            )
            showToast("${device.deviceName} trust set to $nextTrust")
        }
    }

    fun toggleDeviceSyncFlag(device: DeviceRegistryEntity, memories: Boolean? = null, conversations: Boolean? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.devices.upsertDevice(
                device.copy(
                    syncMemoriesEnabled = memories ?: device.syncMemoriesEnabled,
                    syncConversationsEnabled = conversations ?: device.syncConversationsEnabled,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteDevice(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.devices.deleteDevice(id)
            showToast("Device removed from registry.")
        }
    }

    fun launchAccessibilitySettings() {
        viewModelScope.launch {
            deviceControlService.executeAction(
                title = "Open Accessibility Settings",
                description = "Inspect or configure Android Accessibility permission boundaries.",
                actionType = "LAUNCH_ACCESSIBILITY_SETTINGS",
                isSensitive = true
            ) {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                getApplication<Application>().startActivity(intent)
            }
        }
    }

    // Files & Attachments + Document Import into Knowledge Base
    fun importAttachmentFromUri(uri: Uri, ownerType: String = "FILE_VAULT", alsoIndexInKnowledge: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val resolver = app.contentResolver
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            var fileName = "document_${System.currentTimeMillis()}"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        fileName = cursor.getString(idx) ?: fileName
                    }
                }
            }
            val category = when {
                mimeType.startsWith("image/") -> "IMAGE"
                mimeType.startsWith("audio/") -> "AUDIO"
                mimeType.startsWith("video/") -> "VIDEO"
                mimeType.startsWith("text/") || mimeType.contains("pdf") || mimeType.contains("json") -> "DOCUMENT"
                else -> "OTHER"
            }

            try {
                resolver.openInputStream(uri)?.use { stream ->
                    val saved = dataContainer.conversations.attachFile(
                        input = stream,
                        fileName = fileName,
                        mimeType = mimeType,
                        mediaCategory = category,
                        ownerType = ownerType,
                        ownerId = if (ownerType == "MESSAGE") _uiState.value.activeConversationId else null
                    )

                    if (alsoIndexInKnowledge) {
                        val file = dataContainer.attachmentStore.resolveFile(saved)
                        val isTextReadable = mimeType.startsWith("text/") ||
                            fileName.endsWith(".txt", true) ||
                            fileName.endsWith(".md", true) ||
                            fileName.endsWith(".json", true) ||
                            fileName.endsWith(".csv", true)
                        val body = if (isTextReadable && file != null) {
                            file.readText(Charsets.UTF_8).take(8000).ifBlank { "Imported empty text file: $fileName" }
                        } else {
                            "Stored binary file '$fileName' ($mimeType, ${saved.sizeBytes} bytes, SHA-256: ${saved.sha256})."
                        }
                        dataContainer.knowledge.saveKnowledge(
                            KnowledgeEntity(
                                title = fileName,
                                category = "IMPORTED_DOCUMENT",
                                content = body,
                                tags = "${category.lowercase()},imported",
                                isVerified = true,
                                updatedAt = System.currentTimeMillis(),
                                sourceUri = saved.localRelativePath
                            )
                        )
                        showToast("Imported '$fileName' to Files & Knowledge Base.")
                    } else {
                        showToast("Saved '$fileName' to Files & Attachments.")
                    }
                } ?: showToast("Unable to open selected file stream.")
            } catch (e: Exception) {
                showToast("Import failed: ${e.localizedMessage}")
            }
        }
    }

    fun verifyAttachmentsIntegrity() {
        viewModelScope.launch(Dispatchers.IO) {
            val verifiedList = dataContainer.conversations.verifyAttachments()
            val missingCount = verifiedList.count { it.isMissing }
            showToast(
                if (missingCount == 0) "All ${verifiedList.size} local files verified."
                else "$missingCount file(s) missing from local storage."
            )
        }
    }

    fun deleteAttachment(attachment: AttachmentEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.attachmentStore.deleteFile(attachment)
            database.attachmentDao().deleteAttachment(attachment.id)
            showToast("Removed '${attachment.fileName}'.")
        }
    }

    // Settings / App Preferences
    fun setAppPreference(key: String, value: String, valueType: String = "STRING", scope: String = "UI") {
        viewModelScope.launch(Dispatchers.IO) {
            dataContainer.auditAndPreferences.setPreference(
                AppPreferenceEntity(
                    prefKey = key,
                    prefValue = value,
                    valueType = valueType,
                    scope = scope
                )
            )
            showToast("Preference updated.")
        }
    }

    // Stage G: Hard Core & Soft Core Governance Controls
    fun verifyCoreIntegrity() {
        viewModelScope.launch {
            val snap = coreGovernanceController.verifyAllIntegrity()
            if (snap.integrityAlertMessage != null) {
                showToast(snap.integrityAlertMessage)
            } else {
                showToast("Core integrity verified: ${snap.hardCoreVerifiedCount}/${snap.hardCoreComponents.size} HC, ${snap.softCoreVerifiedCount}/${snap.softCoreComponents.size} SC.")
            }
        }
    }

    fun proposeCoreChange(
        targetComponentId: String,
        proposedVersion: String,
        proposedConfigJson: String,
        reason: String,
        requiredPermissions: List<String>,
        riskLevel: RiskLevel
    ) {
        viewModelScope.launch {
            when (
                val outcome = coreGovernanceController.submitChangeRequest(
                    targetComponentId = targetComponentId,
                    proposedVersion = proposedVersion,
                    proposedConfigJson = proposedConfigJson,
                    reason = reason,
                    source = RequestSource.OWNER_UI,
                    requiredPermissions = requiredPermissions,
                    riskLevel = riskLevel
                )
            ) {
                is ChangeSubmissionOutcome.PendingApproval -> {
                    showToast("Change request validated and queued for Owner approval.")
                }
                is ChangeSubmissionOutcome.Rejected -> {
                    showToast("Rejected: ${outcome.reason}")
                }
            }
        }
    }

    fun approveCoreChange(requestId: String) {
        viewModelScope.launch {
            when (val res = coreGovernanceController.approveChangeRequest(requestId, approver = RequestSource.OWNER_UI)) {
                is ChangeApplyOutcome.Verified -> {
                    showToast("Applied & verified ${res.manifest.name} v${res.manifest.currentVersion}.")
                }
                is ChangeApplyOutcome.FailedAndRolledBack -> {
                    showToast("Update failed (${res.reason}). Rolled back to v${res.manifest.currentVersion}.")
                }
                is ChangeApplyOutcome.Rejected -> {
                    showToast("Blocked: ${res.reason}")
                }
            }
        }
    }

    fun rejectCoreChange(requestId: String, reason: String) {
        viewModelScope.launch {
            coreGovernanceController.rejectChangeRequest(requestId, reason, RequestSource.OWNER_UI)
            showToast("Change request rejected.")
        }
    }

    fun rollbackCoreComponent(componentId: String) {
        viewModelScope.launch {
            val restored = coreGovernanceController.rollbackComponent(componentId, initiatedBy = RequestSource.OWNER_UI)
            if (restored != null) {
                showToast("Rolled back ${restored.name} to v${restored.currentVersion}.")
            } else {
                showToast("No recoverable rollback snapshot available.")
            }
        }
    }

    fun engageEmergencyStop(reason: String) {
        mouseEngine.cancelActiveGeneration()
        activeGenerationJob?.cancel()
        activeResearchJob?.cancel()
        _uiState.update {
            it.copy(
                isGenerating = false,
                streamingAssistantText = null,
                researchStatus = it.researchStatus.copy(
                    isRunning = false,
                    isAwaitingApproval = false,
                    stageLabel = "Emergency Stop Engaged",
                    errorMessage = reason
                )
            )
        }
        viewModelScope.launch {
            coreGovernanceController.engageEmergencyStop(reason, RequestSource.OWNER_UI)
            showToast("EMERGENCY STOP ENGAGED — All network, autonomy & AI generation halted.")
        }
    }

    fun releaseEmergencyStop() {
        viewModelScope.launch {
            val released = coreGovernanceController.releaseEmergencyStop(RequestSource.OWNER_UI)
            showToast(if (released) "Emergency Stop released by Owner." else "Emergency Stop release blocked.")
        }
    }

    fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        activeGenerationJob?.cancel()
        mouseEngine.cancelActiveGeneration()
        speechRecognizer?.destroy()
        textToSpeech?.shutdown()
    }
}
