package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.ProfileUpdateProposal
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.data.local.entities.MessageEntity
import com.example.ui.InteractionMode
import com.example.ui.MouseUiState
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentRed
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.CyanPrimaryContainer
import com.example.ui.theme.SurfaceContainerDark
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VioletTertiary

@Composable
fun ChatScreen(
    uiState: MouseUiState,
    onSelectInteractionMode: (InteractionMode) -> Unit,
    onInputChange: (String) -> Unit,
    onSendMessage: () -> Unit,
    onAttachUri: (Uri) -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onSpeakText: (String) -> Unit,
    onConfirmProfileProposal: () -> Unit,
    onDismissProfileProposal: () -> Unit,
    onStopGeneration: () -> Unit = {},
    onToggleLiveWebResearch: (Boolean) -> Unit = {},
    onCancelResearch: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val context = LocalContext.current

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            onStartVoice()
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onAttachUri(uri)
        }
    }

    LaunchedEffect(uiState.messages.size, uiState.streamingAssistantText, uiState.isGenerating) {
        val totalItems = uiState.messages.size + if (uiState.isGenerating) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    val promptSuggestions = when (uiState.interactionMode) {
        InteractionMode.SEARCH -> listOf(
            "Who are you?",
            "What do you remember about me?",
            "Remember that I prefer concise replies",
            "Hardware specs"
        )
        InteractionMode.CONNECTION -> listOf(
            "List configured MCP and REST connections",
            "Summarize tool permission boundaries",
            "Check active local integrations"
        )
        InteractionMode.FULL_ACCESS -> listOf(
            "Show registered control devices",
            "Explain current autonomy & confirmation rules",
            "Check system battery & storage telemetry"
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
    ) {
        // Unified In-Chat 3-Mode Selector (SEARCH | CONNECTION | FULL ACCESS)
        ChatModeSelectorBar(
            uiState = uiState,
            onSelectMode = onSelectInteractionMode,
            onToggleLiveWebResearch = onToggleLiveWebResearch,
            onCancelResearch = onCancelResearch
        )

        // Conversation Messages List (shared across all 3 modes)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(uiState.messages, key = { it.id }) { message ->
                MessageBubble(
                    message = message,
                    onCopy = { text ->
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("ATLAS Response", text))
                    },
                    onSpeak = { text -> onSpeakText(text) }
                )
            }

            if (uiState.isGenerating) {
                item(key = "streaming_assistant_preview") {
                    val liveText = uiState.streamingAssistantText.orEmpty()
                    if (liveText.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp),
                            color = SurfaceVariantDark,
                            border = androidx.compose.foundation.BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth(0.95f)
                                .testTag("streaming_response_bubble")
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = CyanPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    val isNeuralActive =
                                        uiState.builtInModel.status == ModelRuntimeStatus.LOADED_ACTIVE ||
                                            uiState.builtInModel.status == ModelRuntimeStatus.ACTIVELY_GENERATING
                                    Text(
                                        text = if (isNeuralActive) "ATLAS Core AI (Neural Streaming)" else "ATLAS Core (Local Knowledge Mode)",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = CyanPrimary
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = liveText,
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                    color = TextPrimary
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = CyanPrimary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "ATLAS Core (${uiState.interactionMode.label}) thinking locally...",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
        }

        // Conversational Profile Update Confirmation Card
        uiState.pendingProfileProposal?.let { proposal ->
            ProfileUpdateProposalCard(
                proposal = proposal,
                onConfirm = onConfirmProfileProposal,
                onDismiss = onDismissProfileProposal
            )
        }

        // Prompt Suggestions Row
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(promptSuggestions) { prompt ->
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onInputChange(prompt) }
                        .testTag("suggestion_chip_${prompt.take(10)}"),
                    color = SurfaceContainerDark,
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Input & Controls Bar
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            color = SurfaceDark,
            tonalElevation = 6.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("chat_attach_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AttachFile,
                        contentDescription = "Attach Document or Media",
                        tint = TextSecondary
                    )
                }

                IconButton(
                    onClick = {
                        if (uiState.isListeningVoice) {
                            onStopVoice()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("voice_input_button")
                ) {
                    Icon(
                        imageVector = if (uiState.isListeningVoice) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "Voice Input",
                        tint = if (uiState.isListeningVoice) AccentRed else CyanPrimary
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                OutlinedTextField(
                    value = uiState.inputText,
                    onValueChange = onInputChange,
                    placeholder = {
                        Text(
                            text = "${uiState.interactionMode.label}: Ask ATLAS Core (Local AI)...",
                            fontSize = 13.sp,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_input_field"),
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = SurfaceContainerDark,
                        unfocusedContainerColor = SurfaceContainerDark,
                        focusedBorderColor = CyanPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    maxLines = 4
                )

                Spacer(modifier = Modifier.width(8.dp))

                if (uiState.isGenerating) {
                    IconButton(
                        onClick = onStopGeneration,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(AccentRed.copy(alpha = 0.2f))
                            .testTag("stop_generation_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Stop Generation",
                            tint = AccentRed,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onSendMessage,
                        enabled = uiState.inputText.isNotBlank(),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (uiState.inputText.isNotBlank()) CyanPrimary else BorderSubtle)
                            .testTag("send_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send Message",
                            tint = if (uiState.inputText.isNotBlank()) SurfaceDark else TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatModeSelectorBar(
    uiState: MouseUiState,
    onSelectMode: (InteractionMode) -> Unit,
    onToggleLiveWebResearch: (Boolean) -> Unit,
    onCancelResearch: () -> Unit
) {
    val coreTag = when (uiState.builtInModel.status) {
        ModelRuntimeStatus.LOADED_ACTIVE -> "Core: Neural Ready"
        ModelRuntimeStatus.ACTIVELY_GENERATING -> "Core: Neural Generating"
        ModelRuntimeStatus.LOADING, ModelRuntimeStatus.PROVISIONING -> "Core: Loading"
        ModelRuntimeStatus.ERROR -> "Core: Neural Error"
        else -> "Core: Degraded (Knowledge Only)"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = SurfaceDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                InteractionMode.entries.forEach { mode ->
                    val selected = uiState.interactionMode == mode
                    val accent = when (mode) {
                        InteractionMode.SEARCH -> CyanPrimary
                        InteractionMode.CONNECTION -> VioletTertiary
                        InteractionMode.FULL_ACCESS -> AmberSecondary
                    }
                    val icon = when (mode) {
                        InteractionMode.SEARCH -> Icons.Default.Search
                        InteractionMode.CONNECTION -> Icons.Default.Hub
                        InteractionMode.FULL_ACCESS -> Icons.Default.Devices
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectMode(mode) }
                            .testTag("mode_selector_${mode.name}"),
                        color = if (selected) accent.copy(alpha = 0.18f) else SurfaceContainerDark,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (selected) accent else BorderSubtle
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = mode.label,
                                tint = if (selected) accent else TextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 11.sp
                                ),
                                color = if (selected) accent else TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            val perm = uiState.permissionState
            val effectiveMode = if (perm.isInternetEnabled && perm.internetMode == com.example.security.InternetMode.ASK) {
                com.example.security.InternetMode.AUTOMATIC
            } else {
                perm.internetMode
            }
            val webAllowed = effectiveMode != com.example.security.InternetMode.OFFLINE_ONLY && perm.allowWebSearch
            val webAccessLabel = when {
                effectiveMode == com.example.security.InternetMode.OFFLINE_ONLY -> "Web: OFFLINE"
                effectiveMode == com.example.security.InternetMode.ASK -> "Web: ASK"
                perm.allowWebSearch -> "Web: AUTO"
                else -> "Web: OFF"
            }
            val mcpApiLabel = when {
                effectiveMode == com.example.security.InternetMode.OFFLINE_ONLY -> "MCP/API Net: OFFLINE"
                effectiveMode == com.example.security.InternetMode.ASK -> "MCP/API Net: ASK"
                (perm.allowOnlineAi || perm.allowResearchAggregation) -> "MCP/API Net: AUTO"
                else -> "MCP/API Net: OFF"
            }
            val fullAccessNetLabel = when {
                effectiveMode == com.example.security.InternetMode.OFFLINE_ONLY -> "Local Control Only"
                effectiveMode == com.example.security.InternetMode.ASK -> "Remote Net: ASK"
                perm.allowResearchAggregation -> "Remote Net: AUTO"
                else -> "Local Control Only"
            }

            val statusDetail = when (uiState.interactionMode) {
                InteractionMode.SEARCH ->
                    "$coreTag • $webAccessLabel • ${uiState.memories.size} memories • ${uiState.knowledgeList.size} knowledge"
                InteractionMode.CONNECTION ->
                    "$coreTag • $mcpApiLabel • ${uiState.connections.count { it.isEnabled }} enabled integrations"
                InteractionMode.FULL_ACCESS ->
                    "$coreTag • $fullAccessNetLabel • ${uiState.operatingMode.name} • ${uiState.registeredDevices.count { it.trustStatus == "TRUSTED" }} trusted"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = statusDetail,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag("chat_mode_status_banner")
                )

                if (uiState.interactionMode == InteractionMode.SEARCH) {
                    Spacer(modifier = Modifier.width(6.dp))
                    val liveOn = uiState.liveWebResearchEnabled && webAllowed
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = webAllowed) {
                                onToggleLiveWebResearch(!uiState.liveWebResearchEnabled)
                            }
                            .testTag("chat_live_web_toggle"),
                        color = if (liveOn) CyanPrimary.copy(alpha = 0.16f) else SurfaceContainerDark,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (liveOn) CyanPrimary else BorderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (liveOn) Icons.Default.Public else Icons.Default.PublicOff,
                                contentDescription = "Toggle Live Web Research",
                                tint = if (liveOn) CyanPrimary else TextMuted,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (!webAllowed) "Live Web Blocked" else if (liveOn) "Live Web: ON" else "Live Web: OFF",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = if (liveOn) CyanPrimary else TextMuted
                            )
                        }
                    }
                }
            }

            val rStatus = uiState.researchStatus
            val awaitingApproval = rStatus.isAwaitingApproval || uiState.pendingNetworkRequest != null
            if (uiState.interactionMode == InteractionMode.SEARCH && (rStatus.isRunning || awaitingApproval)) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("chat_research_progress_strip"),
                    shape = RoundedCornerShape(8.dp),
                    color = SurfaceContainerDark,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = CyanPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (awaitingApproval) {
                                    "Awaiting network permission dialog..."
                                } else {
                                    "${rStatus.stageLabel} (${rStatus.sourceCount} src)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Cancel",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = AccentRed,
                            modifier = Modifier
                                .clickable { onCancelResearch() }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("chat_cancel_research_button")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileUpdateProposalCard(
    proposal: ProfileUpdateProposal,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("profile_proposal_card"),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceVariantDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, VioletTertiary)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = null,
                    tint = VioletTertiary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Confirm Personal Profile Update?",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Section: ${proposal.sectionLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = CyanPrimary
            )
            Text(
                text = "\"${proposal.content}\"",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(vertical = 4.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("dismiss_profile_proposal_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Dismiss")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onConfirm,
                    modifier = Modifier.testTag("confirm_profile_proposal_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = SurfaceDark)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Confirm & Save", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun MessageBubble(
    message: MessageEntity,
    onCopy: (String) -> Unit,
    onSpeak: (String) -> Unit
) {
    val isUser = message.role == "user"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("message_${message.id}"),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (!isUser) {
            val webGrounded = message.providerUsed.contains("Live Web", ignoreCase = true) ||
                message.sourcesJson.contains("http://", ignoreCase = true) ||
                message.sourcesJson.contains("https://", ignoreCase = true)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 4.dp, start = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(CyanPrimaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "A",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        ),
                        color = CyanPrimary
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = message.providerUsed,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = CyanPrimary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = if (webGrounded || message.isOnline) Icons.Default.Public else Icons.Default.PublicOff,
                    contentDescription = if (webGrounded) "Grounded with Live Web Sources" else "Local Knowledge Only",
                    modifier = Modifier.size(12.dp),
                    tint = if (webGrounded || message.isOnline) AccentGreen else AmberSecondary
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (webGrounded) "Live Web + Local AI" else "Local Only",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = if (webGrounded) AccentGreen else AmberSecondary
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = if (isUser) CyanPrimaryContainer else SurfaceVariantDark,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (isUser) CyanPrimary.copy(alpha = 0.4f) else BorderSubtle
            ),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.85f else 0.95f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        lineHeight = 22.sp,
                        letterSpacing = 0.2.sp
                    ),
                    color = TextPrimary
                )

                val webCitations = androidx.compose.runtime.remember(message.sourcesJson) {
                    try {
                        val arr = org.json.JSONArray(message.sourcesJson)
                        (0 until arr.length())
                            .map { arr.getString(it) }
                            .filter { it.contains("http://", true) || it.contains("https://", true) }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                if (!isUser && webCitations.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Web Sources (${webCitations.size}):",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = CyanPrimary
                    )
                    webCitations.forEach { src ->
                        Text(
                            text = "• $src",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                            color = TextMuted
                        )
                    }
                }

                if (!isUser) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (message.confidence < 1.0f) "Confidence: ${(message.confidence * 100).toInt()}%" else "Verified On-Device",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted,
                            fontSize = 11.sp
                        )

                        Row {
                            IconButton(
                                onClick = { onSpeak(message.content) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Read Aloud",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { onCopy(message.content) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy Text",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
