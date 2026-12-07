package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.security.InternetMode
import com.example.security.NetworkApprovalDecision
import com.example.ui.MouseScreen
import com.example.ui.MouseUiState
import com.example.ui.MouseViewModel
import com.example.ui.components.ActionConfirmDialog
import com.example.ui.components.AtlasPermanentSidebar
import com.example.ui.components.MouseAppBar
import com.example.ui.components.MouseDrawer
import com.example.ui.components.NetworkApprovalDialog
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.ActivityLogsScreen
import com.example.ui.screens.AutonomyScreen
import com.example.ui.screens.BackupRestoreScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.ConnectionsScreen
import com.example.ui.screens.CoreGovernanceScreen
import com.example.ui.screens.DeviceControlScreen
import com.example.ui.screens.FilesAttachmentsScreen
import com.example.ui.screens.KnowledgeScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.PersonalProfileScreen
import com.example.ui.screens.ResearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.DrawerScrimDark
import com.example.ui.theme.MouseTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MouseTheme {
                val viewModel: MouseViewModel = viewModel()
                MouseMainApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
fun MouseMainApp(viewModel: MouseViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 840.dp
        val isDrawerOpenOrOpening = !isWideScreen &&
            (drawerState.isOpen || drawerState.targetValue == DrawerValue.Open)

        LaunchedEffect(isDrawerOpenOrOpening) {
            if (isDrawerOpenOrOpening) {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
        }

        BackHandler(enabled = !isDrawerOpenOrOpening && uiState.currentScreen != MouseScreen.CHAT) {
            viewModel.navigateTo(MouseScreen.CHAT)
        }

        BackHandler(enabled = isDrawerOpenOrOpening) {
            coroutineScope.launch { drawerState.close() }
        }

        val scaffoldContent: @Composable () -> Unit = {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                    MouseAppBar(
                        uiState = uiState,
                        showMenuButton = !isWideScreen,
                        onMenuClick = {
                            if (drawerState.isClosed) {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                coroutineScope.launch { drawerState.open() }
                            } else {
                                coroutineScope.launch { drawerState.close() }
                            }
                        },
                        onLogoClick = {
                            viewModel.navigateTo(MouseScreen.PERSONAL_PROFILE)
                        },
                        onSettingsClick = {
                            viewModel.navigateTo(MouseScreen.SETTINGS)
                        },
                        onToggleInternet = { enabled ->
                            viewModel.toggleMasterInternetPermission(enabled)
                        },
                        onSelectInternetMode = { mode ->
                            viewModel.setInternetMode(mode)
                        }
                    )
                },
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.imePadding()
                    )
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                ) {
                    AtlasScreenHost(
                        uiState = uiState,
                        viewModel = viewModel,
                        isChatInputLocked = isDrawerOpenOrOpening
                    )

                    uiState.pendingNetworkRequest?.let { pendingNet ->
                        NetworkApprovalDialog(
                            pendingRequest = pendingNet,
                            onAllow = {
                                viewModel.resolveNetworkRequest(
                                    pendingNet.spec.requestId,
                                    NetworkApprovalDecision.APPROVED_ONCE
                                )
                            },
                            onDeny = {
                                viewModel.resolveNetworkRequest(
                                    pendingNet.spec.requestId,
                                    NetworkApprovalDecision.DENIED
                                )
                            },
                            onCancel = {
                                viewModel.resolveNetworkRequest(
                                    pendingNet.spec.requestId,
                                    NetworkApprovalDecision.CANCELLED
                                )
                            }
                        )
                    }

                    uiState.pendingAction?.let { pending ->
                        ActionConfirmDialog(
                            pendingAction = pending,
                            onConfirm = { viewModel.confirmPendingAction() },
                            onCancel = { viewModel.cancelPendingAction() }
                        )
                    }
                }
            }
        }

        if (isWideScreen) {
            PermanentNavigationDrawer(
                drawerContent = {
                    AtlasPermanentSidebar(
                        uiState = uiState,
                        onNavigate = { screen -> viewModel.navigateTo(screen) },
                        onNewConversation = { viewModel.startNewConversation() },
                        onSelectConversation = { id -> viewModel.switchConversation(id) },
                        onDeleteConversation = { id -> viewModel.deleteConversation(id) }
                    )
                },
                content = scaffoldContent
            )
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = true,
                scrimColor = DrawerScrimDark,
                drawerContent = {
                    MouseDrawer(
                        uiState = uiState,
                        onNavigate = { screen -> viewModel.navigateTo(screen) },
                        onNewConversation = { viewModel.startNewConversation() },
                        onSelectConversation = { id -> viewModel.switchConversation(id) },
                        onDeleteConversation = { id -> viewModel.deleteConversation(id) },
                        onCloseDrawer = {
                            coroutineScope.launch { drawerState.close() }
                        }
                    )
                },
                content = scaffoldContent
            )
        }
    }
}

@Composable
private fun AtlasScreenHost(
    uiState: MouseUiState,
    viewModel: MouseViewModel,
    isChatInputLocked: Boolean = false
) {
    when (uiState.currentScreen) {
        MouseScreen.CHAT -> {
            ChatScreen(
                uiState = uiState,
                onSelectInteractionMode = { mode -> viewModel.setInteractionMode(mode) },
                onInputChange = { viewModel.setInputText(it) },
                onSendMessage = { viewModel.sendMessage() },
                onStopGeneration = { viewModel.cancelGeneration() },
                onAttachUri = { uri -> viewModel.importAttachmentFromUri(uri, ownerType = "MESSAGE", alsoIndexInKnowledge = false) },
                onStartVoice = { viewModel.startVoiceInput() },
                onStopVoice = { viewModel.stopVoiceInput() },
                onSpeakText = { viewModel.speakText(it) },
                onConfirmProfileProposal = { viewModel.confirmProfileProposal() },
                onDismissProfileProposal = { viewModel.dismissProfileProposal() },
                onToggleLiveWebResearch = { viewModel.setLiveWebResearchEnabled(it) },
                onCancelResearch = { viewModel.cancelActiveResearch() },
                onOpenCoreSettings = { viewModel.navigateTo(MouseScreen.SETTINGS) },
                isInputLocked = isChatInputLocked
            )
        }
        MouseScreen.PERSONAL_PROFILE -> {
            PersonalProfileScreen(
                uiState = uiState,
                onOpenChatForUpdate = { viewModel.navigateTo(MouseScreen.CHAT) }
            )
        }
        MouseScreen.MEMORY -> {
            MemoryScreen(
                memories = uiState.memories,
                onAddMemory = { cat, key, content, imp ->
                    viewModel.addMemory(cat, key, content, imp)
                },
                onDeleteMemory = { id -> viewModel.deleteMemory(id) }
            )
        }
        MouseScreen.KNOWLEDGE -> {
            KnowledgeScreen(
                knowledgeList = uiState.knowledgeList,
                onAddKnowledge = { title, cat, content, tags ->
                    viewModel.addKnowledge(title, cat, content, tags)
                },
                onDeleteKnowledge = { id -> viewModel.deleteKnowledge(id) },
                onImportDocumentUri = { uri ->
                    viewModel.importAttachmentFromUri(uri, ownerType = "KNOWLEDGE", alsoIndexInKnowledge = true)
                }
            )
        }
        MouseScreen.RESEARCH -> {
            ResearchScreen(
                uiState = uiState,
                onConductResearch = { query, includeLiveWeb ->
                    viewModel.conductResearch(query, includeLiveWeb)
                },
                onToggleVerification = { id, currentStatus ->
                    viewModel.toggleResearchVerification(id, currentStatus)
                },
                onToggleLiveWeb = { enabled ->
                    viewModel.setLiveWebResearchEnabled(enabled)
                },
                onSelectSearchProvider = { provider ->
                    viewModel.setSearchProviderType(provider)
                },
                onCancelResearch = {
                    viewModel.cancelActiveResearch()
                }
            )
        }
        MouseScreen.CONNECTIONS -> {
            ConnectionsScreen(
                uiState = uiState,
                onSaveConnection = { name, type, target, auth, caps, confirm ->
                    viewModel.saveConnection(name, type, target, auth, caps, confirm)
                },
                onToggleConnection = { conn -> viewModel.toggleConnectionEnabled(conn) },
                onTestConnection = { conn -> viewModel.testConnectionEndpoint(conn) },
                onDeleteConnection = { id -> viewModel.deleteConnection(id) }
            )
        }
        MouseScreen.DEVICE_CONTROL -> {
            DeviceControlScreen(
                uiState = uiState,
                onRegisterThisDevice = { viewModel.registerCurrentAndroidDevice() },
                onSaveDevice = { name, platform, role, endpoint ->
                    viewModel.saveDevice(name, platform, role, endpointAddress = endpoint)
                },
                onToggleTrust = { device -> viewModel.toggleDeviceTrust(device) },
                onToggleSyncFlags = { device, mems, convs ->
                    viewModel.toggleDeviceSyncFlag(device, mems, convs)
                },
                onDeleteDevice = { id -> viewModel.deleteDevice(id) },
                onLaunchAccessibilitySettings = { viewModel.launchAccessibilitySettings() }
            )
        }
        MouseScreen.FILES_ATTACHMENTS -> {
            FilesAttachmentsScreen(
                uiState = uiState,
                onImportFileUri = { uri ->
                    viewModel.importAttachmentFromUri(uri, ownerType = "FILE_VAULT", alsoIndexInKnowledge = false)
                },
                onVerifyAll = { viewModel.verifyAttachmentsIntegrity() },
                onDeleteAttachment = { att -> viewModel.deleteAttachment(att) }
            )
        }
        MouseScreen.AUTONOMY -> {
            AutonomyScreen(
                uiState = uiState,
                onSelectMode = { mode -> viewModel.setOperatingMode(mode) },
                onLaunchSettings = { viewModel.launchSettings() },
                onLaunchWirelessSettings = { viewModel.launchWirelessSettings() }
            )
        }
        MouseScreen.CORE_GOVERNANCE -> {
            CoreGovernanceScreen(
                snapshot = uiState.coreGovernance,
                onVerifyIntegrity = { viewModel.verifyCoreIntegrity() },
                onProposeChange = { targetId, version, configJson, reason, perms, risk ->
                    viewModel.proposeCoreChange(targetId, version, configJson, reason, perms, risk)
                },
                onApproveChange = { reqId -> viewModel.approveCoreChange(reqId) },
                onRejectChange = { reqId, reason -> viewModel.rejectCoreChange(reqId, reason) },
                onRollbackComponent = { compId -> viewModel.rollbackCoreComponent(compId) },
                onEngageEmergencyStop = { reason -> viewModel.engageEmergencyStop(reason) },
                onReleaseEmergencyStop = { viewModel.releaseEmergencyStop() }
            )
        }
        MouseScreen.ACTIVITY_LOGS -> {
            ActivityLogsScreen(uiState = uiState)
        }
        MouseScreen.BACKUP_RESTORE -> {
            BackupRestoreScreen(
                uiState = uiState,
                onExportBackup = { viewModel.exportBackupJson() },
                onInspectBackup = { json -> viewModel.inspectBackupJson(json) },
                onRestoreBackup = { json, clearExisting ->
                    viewModel.restoreBackup(json, clearExisting)
                }
            )
        }
        MouseScreen.SETTINGS -> {
            SettingsScreen(
                uiState = uiState,
                onSelectInteractionMode = { mode -> viewModel.setInteractionMode(mode) },
                onSetPreference = { key, value, type, scope ->
                    viewModel.setAppPreference(key, value, type, scope)
                },
                onLoadCoreModel = { viewModel.loadBuiltInCoreModel() },
                onUnloadCoreModel = { viewModel.unloadBuiltInCoreModel() },
                onReverifyCoreModel = { viewModel.reverifyBuiltInCoreModel() },
                onRecheckCoreModel = { viewModel.recheckBuiltInCoreModel() },
                onRefreshHardware = { viewModel.refreshHardwareAndTelemetry() },
                onToggleAutoLoad = { enabled -> viewModel.toggleAutoLoadCoreModel(enabled) },
                onToggleMasterInternet = { enabled -> viewModel.toggleMasterInternetPermission(enabled) },
                onSelectInternetMode = { mode -> viewModel.setInternetMode(mode) },
                onToggleSubPermission = { onlineAi, webSearch, research ->
                    viewModel.setSubPermission(onlineAi, webSearch, research)
                },
                onNavigate = { screen -> viewModel.navigateTo(screen) }
            )
        }
        MouseScreen.ABOUT -> {
            AboutScreen()
        }
    }
}
