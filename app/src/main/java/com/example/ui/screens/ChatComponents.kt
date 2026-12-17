package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ai.ProfileUpdateProposal
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.data.local.entities.MessageEntity
import com.example.security.InternetMode
import com.example.ui.InteractionMode
import com.example.ui.MouseUiState
import com.example.ui.components.MarkdownText
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentRed
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.CyanPrimaryContainer
import com.example.ui.theme.SurfaceContainerDark
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.UserBubbleContainer
import com.example.ui.theme.VioletTertiary
import kotlinx.coroutines.delay
import org.json.JSONArray

@Composable
internal fun ChatModeSelectorBar(
    uiState: MouseUiState,
    onSelectMode: (InteractionMode) -> Unit,
    onToggleLiveWebResearch: (Boolean) -> Unit,
    onCancelResearch: () -> Unit
) {
    val coreTag = when (uiState.builtInModel.status) {
        ModelRuntimeStatus.LOADED_ACTIVE -> "Core: Neural Ready"
        ModelRuntimeStatus.ACTIVELY_GENERATING -> "Core: Neural Generating"
        ModelRuntimeStatus.LOADING, ModelRuntimeStatus.PROVISIONING -> "Core: Loading"
        ModelRuntimeStatus.VERIFYING -> "Core: Verifying"
        ModelRuntimeStatus.ERROR -> "Core: Neural Error"
        ModelRuntimeStatus.READY_STANDBY -> "Core: Ready (Standby)"
        ModelRuntimeStatus.UNAVAILABLE_DEGRADED -> "Core: Degraded (Knowledge Only)"
    }

    val perm = uiState.permissionState
    val effectiveMode = if (perm.isInternetEnabled && perm.internetMode == InternetMode.ASK) {
        InternetMode.AUTOMATIC
    } else {
        perm.internetMode
    }
    val webAllowed = effectiveMode != InternetMode.OFFLINE_ONLY && perm.allowWebSearch
    val webAccessLabel = when {
        effectiveMode == InternetMode.OFFLINE_ONLY -> "Web: OFFLINE"
        effectiveMode == InternetMode.ASK -> "Web: ASK"
        perm.allowWebSearch -> "Web: AUTO"
        else -> "Web: OFF"
    }
    val mcpApiLabel = when {
        effectiveMode == InternetMode.OFFLINE_ONLY -> "MCP/API Net: OFFLINE"
        effectiveMode == InternetMode.ASK -> "MCP/API Net: ASK"
        (perm.allowOnlineAi || perm.allowResearchAggregation) -> "MCP/API Net: AUTO"
        else -> "MCP/API Net: OFF"
    }
    val fullAccessNetLabel = when {
        effectiveMode == InternetMode.OFFLINE_ONLY -> "Local Control Only"
        effectiveMode == InternetMode.ASK -> "Remote Net: ASK"
        perm.allowResearchAggregation -> "Remote Net: AUTO"
        else -> "Local Control Only"
    }

    val statusDetail = when (uiState.interactionMode) {
        InteractionMode.SEARCH ->
            "$coreTag • $webAccessLabel • ${uiState.memories.size} memories"
        InteractionMode.CONNECTION ->
            "$coreTag • $mcpApiLabel • ${uiState.connections.count { it.isEnabled }} active"
        InteractionMode.FULL_ACCESS ->
            "$coreTag • $fullAccessNetLabel • ${uiState.operatingMode.name}"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BackgroundDark)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Sleek segmented mode pill
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = SurfaceContainerDark,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(0.75.dp, BorderSubtle)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                    val containerColor by animateColorAsState(
                        targetValue = if (selected) accent.copy(alpha = 0.16f) else SurfaceContainerDark,
                        label = "mode_tab_bg"
                    )
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .clickable { onSelectMode(mode) }
                            .testTag("mode_selector_${mode.name}"),
                        color = containerColor,
                        border = if (selected) BorderStroke(0.75.dp, accent.copy(alpha = 0.6f)) else null,
                        shape = RoundedCornerShape(11.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = mode.label,
                                tint = if (selected) accent else TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Compact single-line status micro-row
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
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp)
                    .testTag("chat_mode_status_banner")
            )

            if (uiState.interactionMode == InteractionMode.SEARCH) {
                Spacer(modifier = Modifier.width(8.dp))
                val liveOn = uiState.liveWebResearchEnabled && webAllowed
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minHeight = 32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = webAllowed) {
                            onToggleLiveWebResearch(!uiState.liveWebResearchEnabled)
                        }
                        .semantics(mergeDescendants = true) {}
                        .testTag("chat_live_web_toggle"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (liveOn) CyanPrimary.copy(alpha = 0.14f) else SurfaceContainerDark,
                        border = BorderStroke(
                            0.75.dp,
                            if (liveOn) CyanPrimary.copy(alpha = 0.65f) else BorderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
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
                                text = when {
                                    !webAllowed -> "Web Blocked"
                                    liveOn -> "Live Web: ON"
                                    else -> "Live Web: OFF"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = if (liveOn) CyanPrimary else TextMuted
                            )
                        }
                    }
                }
            }
        }

        val rStatus = uiState.researchStatus
        val awaitingApproval = rStatus.isAwaitingApproval || uiState.pendingNetworkRequest != null
        if (uiState.interactionMode == InteractionMode.SEARCH && (rStatus.isRunning || awaitingApproval)) {
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_research_progress_strip"),
                shape = RoundedCornerShape(10.dp),
                color = SurfaceContainerDark,
                border = BorderStroke(0.75.dp, CyanPrimary.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = CyanPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (awaitingApproval) {
                                "Awaiting network permission..."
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
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = AccentRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onCancelResearch() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("chat_cancel_research_button")
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChatWelcomeSection(
    interactionMode: InteractionMode,
    promptSuggestions: List<String>,
    onSelectPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag("chat_welcome_section"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = CircleShape,
            color = CyanPrimaryContainer.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.55f))
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = CyanPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = stringResource(R.string.chat_welcome_title),
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "${interactionMode.label} • ${interactionMode.shortHint}",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 460.dp)
        )

        Spacer(modifier = Modifier.height(22.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 540.dp)
                .testTag("chat_welcome_suggestions"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.chat_suggested_prompts_label),
                style = MaterialTheme.typography.labelSmall.copy(
                    letterSpacing = 0.8.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = TextMuted,
                modifier = Modifier.padding(horizontal = 4.dp)
            )

            promptSuggestions.forEach { prompt ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectPrompt(prompt) }
                        .testTag("suggestion_chip_${prompt.take(10)}"),
                    color = SurfaceContainerDark,
                    border = BorderStroke(0.75.dp, BorderSubtle),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = CyanPrimary.copy(alpha = 0.75f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun StreamingAssistantBubble(
    liveText: String,
    modelStatus: ModelRuntimeStatus,
    interactionMode: InteractionMode
) {
    val isNeuralActive = modelStatus == ModelRuntimeStatus.LOADED_ACTIVE ||
        modelStatus == ModelRuntimeStatus.ACTIVELY_GENERATING

    if (liveText.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = 6.dp,
                bottomEnd = 18.dp
            ),
            color = SurfaceVariantDark,
            border = BorderStroke(0.75.dp, CyanPrimary.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .testTag("streaming_response_bubble")
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 2.dp,
                        color = CyanPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isNeuralActive) "ATLAS Core AI (Neural Streaming)" else "ATLAS Core (Local Knowledge Mode)",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = CyanPrimary
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                MarkdownText(
                    markdown = liveText,
                    baseTextStyle = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                    textColor = TextPrimary
                )
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = CyanPrimary
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "ATLAS Core (${interactionMode.label}) thinking locally...",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = TextSecondary
            )
        }
    }
}

@Composable
internal fun ProfileUpdateProposalCard(
    proposal: ProfileUpdateProposal,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("profile_proposal_card"),
        shape = RoundedCornerShape(14.dp),
        color = SurfaceVariantDark,
        border = BorderStroke(0.75.dp, VioletTertiary.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = null,
                    tint = VioletTertiary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Save to Personal Profile?",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = proposal.sectionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = CyanPrimary
            )
            Text(
                text = "\"${proposal.content}\"",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(vertical = 6.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("dismiss_profile_proposal_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Dismiss")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onConfirm,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("confirm_profile_proposal_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimary,
                        contentColor = SurfaceDark
                    )
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Confirm & Save", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun MessageBubble(
    message: MessageEntity,
    onCopy: (String) -> Unit,
    onSpeak: (String) -> Unit,
    onOpenCoreSettings: (() -> Unit)? = null
) {
    val isUser = message.role == "user"
    val isDegradedKnowledge = !isUser &&
        !message.providerUsed.contains("Neural", ignoreCase = true) &&
        (message.providerUsed.contains("Knowledge Engine", ignoreCase = true) ||
            message.sourcesJson.contains("Degraded Mode", ignoreCase = true))
    var copiedFeedback by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500)
            copiedFeedback = false
        }
    }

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
                modifier = Modifier.padding(bottom = 5.dp, start = 4.dp)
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
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(8.dp))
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
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 18.dp
            ),
            color = if (isUser) UserBubbleContainer else SurfaceContainerDark,
            border = BorderStroke(
                0.75.dp,
                if (isUser) CyanPrimary.copy(alpha = 0.35f) else BorderSubtle
            ),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.84f else 0.96f)
        ) {
            Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                if (isUser) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextPrimary
                    )
                } else {
                    MarkdownText(
                        markdown = message.content,
                        baseTextStyle = MaterialTheme.typography.bodyLarge,
                        textColor = TextPrimary
                    )
                }

                val webCitations = remember(message.sourcesJson) {
                    try {
                        val arr = JSONArray(message.sourcesJson)
                        (0 until arr.length())
                            .map { arr.getString(it) }
                            .filter { it.contains("http://", true) || it.contains("https://", true) }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                if (!isUser && webCitations.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = SurfaceDark,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.5.dp, BorderSubtle)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Web Sources (${webCitations.size}):",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 10.sp
                                ),
                                color = CyanPrimary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            webCitations.forEach { src ->
                                Text(
                                    text = "• $src",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    ),
                                    color = TextMuted
                                )
                            }
                        }
                    }
                }

                if (!isUser) {
                    if (isDegradedKnowledge && onOpenCoreSettings != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(
                            onClick = onOpenCoreSettings,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("open_core_settings_chip_${message.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                tint = CyanPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Open ATLAS Core Settings",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = CyanPrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                isDegradedKnowledge -> "Local Knowledge Mode (No Neural Inference)"
                                message.confidence < 1.0f -> "Confidence ${(message.confidence * 100).toInt()}%"
                                message.providerUsed.contains("Local Neural Engine", ignoreCase = true) -> "On-Device Neural Inference"
                                else -> "Verified On-Device"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = TextMuted,
                            modifier = Modifier.weight(1f)
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onSpeak(message.content) },
                                modifier = Modifier.testTag("speak_message_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = stringResource(R.string.chat_speak_response_desc),
                                    tint = TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    onCopy(message.content)
                                    copiedFeedback = true
                                },
                                modifier = Modifier.testTag("copy_message_${message.id}")
                            ) {
                                Icon(
                                    imageVector = if (copiedFeedback) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = if (copiedFeedback) {
                                        stringResource(R.string.chat_copied_feedback)
                                    } else {
                                        stringResource(R.string.chat_copy_response_desc)
                                    },
                                    tint = if (copiedFeedback) AccentGreen else TextSecondary,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
