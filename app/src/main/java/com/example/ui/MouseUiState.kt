package com.example.ui

import com.example.ai.ProfileUpdateProposal
import com.example.ai.providers.HardwareAudit
import com.example.ai.runtime.ManagedModel
import com.example.ai.runtime.RuntimeMetrics
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.AttachmentEntity
import com.example.data.local.entities.BackupHistoryEntity
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.DeviceRegistryEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ResearchEntity
import com.example.data.local.entities.SecurityAuditEntity
import com.example.data.local.entities.ToolConnectionEntity
import com.example.data.local.entities.ToolExecutionLogEntity
import com.example.security.CoreGovernanceSnapshot
import com.example.security.NetworkAuditEvent
import com.example.security.OperatingMode
import com.example.security.PendingAction
import com.example.security.PendingNetworkRequest
import com.example.security.PermissionState
import com.example.service.DeviceTelemetry
import com.example.service.ResearchProgressState
import com.example.service.WebSearchProviderType

enum class MouseScreen {
    CHAT,
    PERSONAL_PROFILE,
    MEMORY,
    KNOWLEDGE,
    RESEARCH,
    CONNECTIONS,
    DEVICE_CONTROL,
    FILES_ATTACHMENTS,
    AUTONOMY,
    CORE_GOVERNANCE,
    ACTIVITY_LOGS,
    BACKUP_RESTORE,
    SETTINGS,
    ABOUT
}

enum class InteractionMode(val label: String, val shortHint: String) {
    SEARCH("SEARCH", "Chat • Memory • Knowledge • Research • Media"),
    CONNECTION("CONNECTION", "MCP • REST APIs • Tools • Integrations"),
    FULL_ACCESS("FULL ACCESS", "Device Control • Actions • Host Bridges")
}

data class MouseUiState(
    val currentScreen: MouseScreen = MouseScreen.CHAT,
    val interactionMode: InteractionMode = InteractionMode.SEARCH,
    val activeConversationId: String = "",
    val conversations: List<ConversationEntity> = emptyList(),
    val messages: List<MessageEntity> = emptyList(),
    val isGenerating: Boolean = false,
    val streamingAssistantText: String? = null,
    val inputText: String = "",
    val isListeningVoice: Boolean = false,
    val permissionState: PermissionState = PermissionState(),
    val operatingMode: OperatingMode = OperatingMode.INTELLIGENT,
    val pendingAction: PendingAction? = null,
    val pendingNetworkRequest: PendingNetworkRequest? = null,
    val pendingProfileProposal: ProfileUpdateProposal? = null,
    val hardwareAudit: HardwareAudit? = null,
    val telemetry: DeviceTelemetry? = null,
    val memories: List<MemoryEntity> = emptyList(),
    val knowledgeList: List<KnowledgeEntity> = emptyList(),
    val researchList: List<ResearchEntity> = emptyList(),
    val liveWebResearchEnabled: Boolean = false,
    val searchProviderType: WebSearchProviderType = WebSearchProviderType.WIKIPEDIA_PUBLIC_API,
    val researchStatus: ResearchProgressState = ResearchProgressState(),
    val auditLogs: List<SecurityAuditEntity> = emptyList(),
    val connections: List<ToolConnectionEntity> = emptyList(),
    val toolExecutionLogs: List<ToolExecutionLogEntity> = emptyList(),
    val registeredDevices: List<DeviceRegistryEntity> = emptyList(),
    val attachments: List<AttachmentEntity> = emptyList(),
    val backupHistory: List<BackupHistoryEntity> = emptyList(),
    val appPreferences: List<AppPreferenceEntity> = emptyList(),
    val lastToolTestResult: String? = null,
    val builtInModel: ManagedModel = ManagedModel(),
    val activeModelMetrics: RuntimeMetrics? = null,
    val autoLoadCoreModel: Boolean = true,
    val networkAuditEvents: List<NetworkAuditEvent> = emptyList(),
    val coreGovernance: CoreGovernanceSnapshot = CoreGovernanceSnapshot(),
    val toastMessage: String? = null
)
