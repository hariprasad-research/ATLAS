package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entities.ResearchEntity
import com.example.security.InternetMode
import com.example.service.WebSearchProviderType
import com.example.ui.MouseUiState
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentRed
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.SurfaceContainerDark
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ResearchScreen(
    uiState: MouseUiState,
    onConductResearch: (query: String, includeLiveWeb: Boolean) -> Unit,
    onToggleVerification: (id: String, currentStatus: String) -> Unit,
    onToggleLiveWeb: ((Boolean) -> Unit)? = null,
    onSelectSearchProvider: (WebSearchProviderType) -> Unit = {},
    onCancelResearch: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var researchQuery by remember { mutableStateOf("") }
    var localIncludeLiveWeb by remember { mutableStateOf(uiState.liveWebResearchEnabled) }
    val includeLiveWeb = if (onToggleLiveWeb != null) uiState.liveWebResearchEnabled else localIncludeLiveWeb

    val perm = uiState.permissionState
    val effectiveMode = if (perm.isInternetEnabled && perm.internetMode == InternetMode.ASK) {
        InternetMode.AUTOMATIC
    } else {
        perm.internetMode
    }
    val canRequestWeb = effectiveMode != InternetMode.OFFLINE_ONLY && perm.allowWebSearch
    val statusColor = when (effectiveMode) {
        InternetMode.ASK -> CyanPrimary
        InternetMode.AUTOMATIC -> AccentGreen
        InternetMode.OFFLINE_ONLY -> AmberSecondary
    }
    val progress = uiState.researchStatus
    val awaitingApproval = progress.isAwaitingApproval || uiState.pendingNetworkRequest != null

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.TravelExplore, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(28.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Independent Research Lab",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary
                    )
                    Text(
                        text = when {
                            effectiveMode == InternetMode.OFFLINE_ONLY -> "Mode: OFFLINE ONLY (Local Archives)"
                            !perm.allowWebSearch -> "Channel OFF: Web Search Disabled"
                            effectiveMode == InternetMode.ASK -> "Mode: ASK (Per-Request Dialog Approval)"
                            else -> "Mode: AUTOMATIC (Non-Sensitive GET)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                        modifier = Modifier.testTag("research_network_mode_label")
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Live Web Switch + Provider Selector + Permission Advisory
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("research_permission_banner"),
            shape = RoundedCornerShape(12.dp),
            color = SurfaceContainerDark,
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = if (canRequestWeb) Icons.Default.Public else Icons.Default.PublicOff,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Live Web Research",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (canRequestWeb) TextPrimary else TextMuted
                            )
                            Text(
                                text = when {
                                    effectiveMode == InternetMode.OFFLINE_ONLY ->
                                        "Blocked by OFFLINE ONLY policy. Answering locally."
                                    !perm.allowWebSearch ->
                                        "Web Search channel disabled in Settings → Network & Privacy."
                                    includeLiveWeb && effectiveMode == InternetMode.ASK ->
                                        "ON: Prompts pre-flight dialog before each external HTTP request."
                                    includeLiveWeb ->
                                        "ON: Auto-allows ordinary public GET; still confirms sensitive targets."
                                    else ->
                                        "OFF: Synthesizes strictly from local Knowledge, Memory & Research."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                    Switch(
                        checked = includeLiveWeb && canRequestWeb,
                        onCheckedChange = { checked ->
                            if (onToggleLiveWeb != null) onToggleLiveWeb(checked) else localIncludeLiveWeb = checked
                        },
                        enabled = canRequestWeb,
                        modifier = Modifier.testTag("research_live_web_switch")
                    )
                }

                if (includeLiveWeb && canRequestWeb) {
                    HorizontalDivider(color = BorderSubtle)
                    Text(
                        text = "WEB RETRIEVAL SOURCE STRATEGY",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = TextMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WebSearchProviderType.entries.forEach { providerType ->
                            val selected = uiState.searchProviderType == providerType
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelectSearchProvider(providerType) }
                                    .testTag("research_provider_${providerType.name}"),
                                color = if (selected) CyanPrimary.copy(alpha = 0.16f) else SurfaceDark,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (selected) CyanPrimary else BorderSubtle
                                )
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = providerType.displayName,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (selected) CyanPrimary else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = uiState.searchProviderType.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }
        }

        // Progress, Pending Approval & Error / Source Strip
        if (progress.isRunning || awaitingApproval || progress.errorMessage != null || progress.sources.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("research_progress_card"),
                shape = RoundedCornerShape(10.dp),
                color = SurfaceVariantDark,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    when {
                        progress.errorMessage != null -> AmberSecondary
                        awaitingApproval -> CyanPrimary
                        else -> BorderSubtle
                    }
                )
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = when {
                                    awaitingApproval -> Icons.Default.HourglassTop
                                    progress.errorMessage != null -> Icons.Default.ErrorOutline
                                    else -> Icons.Default.Public
                                },
                                contentDescription = null,
                                tint = if (progress.errorMessage != null) AmberSecondary else CyanPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (awaitingApproval) {
                                    "Awaiting network approval dialog..."
                                } else {
                                    progress.stageLabel
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = TextPrimary,
                                modifier = Modifier.testTag(
                                    if (awaitingApproval) "research_pending_approval_banner" else "research_stage_label"
                                )
                            )
                        }
                        if (progress.isRunning || uiState.isGenerating) {
                            OutlinedButton(
                                onClick = onCancelResearch,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cancel_research_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel Research", modifier = Modifier.size(16.dp), tint = AccentRed)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Cancel", color = AccentRed, fontSize = 12.sp)
                            }
                        }
                    }

                    if (progress.isRunning) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = CyanPrimary,
                            trackColor = SurfaceDark
                        )
                    }

                    progress.errorMessage?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberSecondary,
                            modifier = Modifier.testTag("research_error_banner")
                        )
                    }

                    if (progress.sources.isNotEmpty() || progress.lastCompletedAt != null) {
                        val timeText = progress.lastCompletedAt?.let {
                            SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it))
                        } ?: "in progress"
                        Text(
                            text = "Retrieved sources: ${progress.sourceCount} • Updated: $timeText",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = CyanPrimary,
                            modifier = Modifier.testTag("research_source_count_label")
                        )
                        progress.sources.take(3).forEach { src ->
                            val srcTime = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(src.retrievedAt))
                            Text(
                                text = "• [${src.status}] ${src.url} ($srcTime)",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                                color = if (src.status == "RETRIEVED") TextSecondary else AmberSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Input Field
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = researchQuery,
                onValueChange = { researchQuery = it },
                placeholder = { Text("Enter topic, question, or https:// URL...", color = TextMuted, fontSize = 13.sp) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("research_query_field"),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = SurfaceDark,
                    unfocusedContainerColor = SurfaceDark,
                    focusedBorderColor = CyanPrimary,
                    unfocusedBorderColor = BorderSubtle,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                singleLine = true
            )

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = {
                    if (researchQuery.isNotBlank()) {
                        onConductResearch(researchQuery, includeLiveWeb && canRequestWeb)
                        researchQuery = ""
                    }
                },
                enabled = researchQuery.isNotBlank() && !uiState.isGenerating,
                modifier = Modifier
                    .height(52.dp)
                    .testTag("conduct_research_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanPrimary,
                    contentColor = SurfaceDark
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (uiState.isGenerating) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = SurfaceDark, strokeWidth = 2.dp)
                } else {
                    Text("Investigate", fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Research Archive List
        Text(
            text = "SYNTHESIZED RESEARCH ARCHIVES (${uiState.researchList.size})",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            color = TextMuted
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (uiState.researchList.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No research records compiled yet.", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(uiState.researchList, key = { it.id }) { item ->
                    ResearchCard(
                        research = item,
                        onToggleStatus = { onToggleVerification(item.id, item.verificationStatus) }
                    )
                }
            }
        }
    }
}

@Composable
fun ResearchCard(
    research: ResearchEntity,
    onToggleStatus: () -> Unit
) {
    val parsedSources = remember(research.sourcesJson) {
        try {
            val arr = JSONArray(research.sourcesJson)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            listOf(research.sourcesJson)
        }
    }
    val usedLiveWeb = research.publisher.contains("Web +", ignoreCase = true) ||
        parsedSources.any { it.contains("http://", ignoreCase = true) || it.contains("https://", ignoreCase = true) }
    val timestampStr = remember(research.researchTimestamp) {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(research.researchTimestamp))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("research_card_${research.id.take(8)}"),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceVariantDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = (if (usedLiveWeb) AccentGreen else AmberSecondary).copy(alpha = 0.16f),
                        modifier = Modifier.testTag("research_origin_badge_${research.id.take(8)}")
                    ) {
                        Text(
                            text = if (usedLiveWeb) "LIVE WEB + LOCAL" else "LOCAL ONLY",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                            color = if (usedLiveWeb) AccentGreen else AmberSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = timestampStr,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                        color = TextMuted
                    )
                }

                // Verification Pill Button
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onToggleStatus() }
                        .testTag("toggle_verification_${research.id.take(8)}"),
                    color = when (research.verificationStatus) {
                        "VERIFIED" -> AccentGreen.copy(alpha = 0.15f)
                        "UNVERIFIED" -> AmberSecondary.copy(alpha = 0.15f)
                        else -> AccentRed.copy(alpha = 0.15f)
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        when (research.verificationStatus) {
                            "VERIFIED" -> AccentGreen
                            "UNVERIFIED" -> AmberSecondary
                            else -> AccentRed
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            tint = when (research.verificationStatus) {
                                "VERIFIED" -> AccentGreen
                                "UNVERIFIED" -> AmberSecondary
                                else -> AccentRed
                            },
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = research.verificationStatus,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                            color = when (research.verificationStatus) {
                                "VERIFIED" -> AccentGreen
                                "UNVERIFIED" -> AmberSecondary
                                else -> AccentRed
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = research.question,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = TextPrimary
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = research.answer,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                color = TextSecondary
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Sources (${parsedSources.size}):",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = CyanPrimary
            )
            parsedSources.forEach { src ->
                Text(
                    text = "• $src",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    color = TextMuted
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${research.publisher} • Confidence: ${(research.confidence * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = AmberSecondary
            )
        }
    }
}
