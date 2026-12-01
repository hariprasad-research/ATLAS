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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.MouseUiState
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentRed
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.CyanPrimaryContainer
import com.example.ui.theme.SurfaceContainerDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VioletTertiary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class UnifiedLogRow(
    val id: String,
    val stream: String,
    val title: String,
    val detail: String,
    val status: String,
    val timestamp: Long,
    val accent: Color
)

@Composable
fun ActivityLogsScreen(
    uiState: MouseUiState,
    modifier: Modifier = Modifier
) {
    var selectedStream by remember { mutableStateOf("ALL") }
    val streams = listOf("ALL", "SECURITY", "TOOLS", "NETWORK", "BACKUPS")

    val unifiedLogs = remember(
        uiState.auditLogs,
        uiState.toolExecutionLogs,
        uiState.networkAuditEvents,
        uiState.backupHistory
    ) {
        val rows = mutableListOf<UnifiedLogRow>()

        uiState.auditLogs.forEach { a ->
            rows.add(
                UnifiedLogRow(
                    id = "sec_${a.id}",
                    stream = "SECURITY",
                    title = "${a.action} (${a.operatingMode})",
                    detail = a.details,
                    status = a.status,
                    timestamp = a.timestamp,
                    accent = if (a.status == "BLOCKED") AccentRed else AccentGreen
                )
            )
        }

        uiState.toolExecutionLogs.forEach { t ->
            rows.add(
                UnifiedLogRow(
                    id = "tool_${t.id}",
                    stream = "TOOLS",
                    title = "${t.toolName} [${t.operatingMode}]",
                    detail = "${t.requestSummary}\n${t.responseSummary ?: ""}".trim(),
                    status = t.status,
                    timestamp = t.executedAt,
                    accent = when (t.status) {
                        "SUCCESS" -> CyanPrimary
                        "BLOCKED" -> AmberSecondary
                        else -> AccentRed
                    }
                )
            )
        }

        uiState.networkAuditEvents.forEachIndexed { idx, n ->
            rows.add(
                UnifiedLogRow(
                    id = "net_${n.id}_$idx",
                    stream = "NETWORK",
                    title = "${n.caller} -> ${n.destination}",
                    detail = n.policyReason,
                    status = if (n.wasBlocked) "BLOCKED" else "PERMITTED",
                    timestamp = n.timestamp,
                    accent = if (n.wasBlocked) AmberSecondary else AccentGreen
                )
            )
        }

        uiState.backupHistory.forEach { b ->
            rows.add(
                UnifiedLogRow(
                    id = "bak_${b.id}",
                    stream = "BACKUPS",
                    title = "${b.operationType} (${b.archiveFormat})",
                    detail = b.recordSummaryJson,
                    status = b.status,
                    timestamp = b.timestamp,
                    accent = VioletTertiary
                )
            )
        }

        rows.sortedByDescending { it.timestamp }
    }

    val filtered = unifiedLogs.filter {
        selectedStream == "ALL" || it.stream == selectedStream
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp)
            .testTag("activity_logs_screen")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.History, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(28.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "Activity & Execution Logs",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary
                )
                Text(
                    text = "${unifiedLogs.size} total security, tool, network & backup events",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(streams) { stream ->
                val selected = selectedStream == stream
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { selectedStream = stream },
                    color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                ) {
                    Text(
                        text = stream,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (selected) CyanPrimary else TextSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No activity logs recorded in this stream yet.", color = TextMuted)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { row ->
                    val timeStr = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(row.timestamp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceVariantDark,
                        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${row.stream} • ${row.status}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = row.accent
                                )
                                Text(
                                    text = timeStr,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                                    color = TextMuted
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = row.title,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = TextPrimary
                            )
                            if (row.detail.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = row.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
