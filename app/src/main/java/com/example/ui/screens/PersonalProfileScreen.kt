package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.PersonalProfileExtractor
import com.example.ai.ProfileFactItem
import com.example.ai.ProfileProvenance
import com.example.ui.MouseUiState
import com.example.ui.theme.AccentGreen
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Strictly VIEW-ONLY Personal Knowledge Profile.
 * Contains zero Edit/Add/Delete buttons or input forms; all updates happen conversationally
 * through ATLAS Chat / Terminal with explicit owner confirmation.
 */
@Composable
fun PersonalProfileScreen(
    uiState: MouseUiState,
    onOpenChatForUpdate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val snapshot = remember(
        uiState.memories,
        uiState.knowledgeList,
        uiState.researchList,
        uiState.conversations,
        uiState.attachments
    ) {
        PersonalProfileExtractor.buildProfile(
            memories = uiState.memories,
            knowledge = uiState.knowledgeList,
            research = uiState.researchList,
            conversations = uiState.conversations,
            attachments = uiState.attachments
        )
    }

    var inspectedFact by remember { mutableStateOf<ProfileFactItem?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("personal_profile_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Identity Dossier Header
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = SurfaceVariantDark,
                border = androidx.compose.foundation.BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(CyanPrimaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccountCircle,
                                contentDescription = "Personal Knowledge Profile",
                                tint = CyanPrimary,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Personal Knowledge Profile",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = TextPrimary
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "View Only",
                                    tint = AmberSecondary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "STRICTLY VIEW-ONLY INTELLIGENCE DOSSIER",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.8.sp
                                    ),
                                    color = AmberSecondary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "ATLAS maintains this structured portrait from confirmed conversations, stored personal memories, knowledge items, and research. Manual editing is disabled here—discuss changes in Chat / Terminal and confirm updates there.",
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = TextSecondary
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Summary Provenance Counters
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProfileStatChip("Confirmed", snapshot.confirmedCount, AccentGreen, Modifier.weight(1f))
                        ProfileStatChip("Preferences", snapshot.preferenceCount, CyanPrimary, Modifier.weight(1f))
                        ProfileStatChip("Inferred", snapshot.inferredCount, VioletTertiary, Modifier.weight(1f))
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = onOpenChatForUpdate,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_open_chat_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimaryContainer,
                            contentColor = CyanPrimary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Update Profile via Chat / Terminal", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 7 Structured Sections
        items(snapshot.sections, key = { it.type.name }) { section ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_section_${section.type.name}"),
                shape = RoundedCornerShape(14.dp),
                color = SurfaceDark,
                border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = section.type.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = CyanPrimary
                    )
                    Text(
                        text = section.type.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        section.items.forEach { fact ->
                            ProfileFactCard(
                                fact = fact,
                                onInspectSource = { inspectedFact = fact }
                            )
                        }
                    }
                }
            }
        }
    }

    inspectedFact?.let { fact ->
        val dateText = if (fact.timestamp > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(fact.timestamp))
        } else {
            "N/A"
        }
        AlertDialog(
            onDismissRequest = { inspectedFact = null },
            icon = {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = CyanPrimary)
            },
            title = {
                Text("Source Inspection (Read-Only)", color = TextPrimary, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(fact.title, style = MaterialTheme.typography.titleSmall, color = CyanPrimary)
                    Text(fact.detail, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    Surface(
                        color = SurfaceContainerDark,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Provenance: ${fact.provenance.label}", style = MaterialTheme.typography.labelSmall, color = AmberSecondary)
                            Text("Source Store: ${fact.sourceType}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Text("Record ID: ${fact.sourceId}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = TextMuted)
                            Text("Context: ${fact.sourceSummary}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Text("Recorded: $dateText", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectedFact = null }) {
                    Text("Close", color = CyanPrimary)
                }
            },
            containerColor = SurfaceDark
        )
    }
}

@Composable
private fun ProfileStatChip(
    label: String,
    count: Int,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = SurfaceContainerDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = color
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun ProfileFactCard(
    fact: ProfileFactItem,
    onInspectSource: () -> Unit
) {
    val badgeColor = when (fact.provenance) {
        ProfileProvenance.CONFIRMED -> AccentGreen
        ProfileProvenance.USER_STATED_PREFERENCE -> CyanPrimary
        ProfileProvenance.INFERRED_PATTERN -> VioletTertiary
        ProfileProvenance.UNKNOWN -> TextMuted
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onInspectSource() }
            .testTag("profile_fact_${fact.id.take(18)}"),
        color = SurfaceContainerDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = badgeColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = fact.provenance.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "Inspect Source",
                        tint = TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Inspect Source",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = TextMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = fact.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = fact.detail,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                color = TextSecondary
            )
        }
    }
}
