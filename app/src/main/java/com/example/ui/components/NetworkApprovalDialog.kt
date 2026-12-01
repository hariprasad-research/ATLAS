package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.security.NetworkAuditTracker
import com.example.security.PendingNetworkRequest
import com.example.ui.theme.AccentRed
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.SurfaceContainerDark
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun NetworkApprovalDialog(
    pendingRequest: PendingNetworkRequest,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onCancel: () -> Unit
) {
    val spec = pendingRequest.spec
    val isSensitive = spec.containsSensitiveData
    var sensitiveAckChecked by remember(spec.requestId) { mutableStateOf(false) }

    val canAllow = if (isSensitive) sensitiveAckChecked else true

    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("network_approval_dialog"),
        containerColor = SurfaceDark,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        icon = {
            Icon(
                imageVector = if (isSensitive) Icons.Default.Warning else Icons.Default.Public,
                contentDescription = if (isSensitive) "Sensitive Data Transmission Warning" else "Outbound Network Request",
                tint = if (isSensitive) AccentRed else CyanPrimary,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = if (isSensitive) "Sensitive Network Request" else "Approve Network Request?",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(AmberSecondary.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "POLICY: ${pendingRequest.modeAtRequest.label}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                            color = AmberSecondary
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(CyanPrimary.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "SINGLE REQUEST ONLY",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                            color = CyanPrimary
                        )
                    }
                    if (pendingRequest.queuedCount > 1) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(CyanPrimary.copy(alpha = 0.2f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                .testTag("network_queue_badge")
                        ) {
                            Text(
                                text = "1 OF ${pendingRequest.queuedCount} QUEUED",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                                color = CyanPrimary
                            )
                        }
                    }
                }

                if (isSensitive) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sensitive_transmission_warning"),
                        shape = RoundedCornerShape(10.dp),
                        color = AccentRed.copy(alpha = 0.12f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, AccentRed)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = AccentRed, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "SEPARATE SENSITIVE CONFIRMATION REQUIRED",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = AccentRed
                                )
                            }
                            spec.sensitiveDataReasons.forEach { reason ->
                                Text(
                                    text = "• $reason",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimary
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = sensitiveAckChecked,
                            onCheckedChange = { sensitiveAckChecked = it },
                            modifier = Modifier.testTag("sensitive_transmission_checkbox"),
                            colors = CheckboxDefaults.colors(checkedColor = AccentRed)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "I confirm sending sensitive data once to ${spec.host}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextPrimary
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = TextMuted, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "This approval applies to this request only and is never reused automatically.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = SurfaceContainerDark,
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ApprovalDetailRow("Purpose", spec.purpose)
                        HorizontalDivider(color = BorderSubtle)
                        ApprovalDetailRow("Caller & Mode", "${spec.featureCaller} (${spec.interactionMode})")
                        HorizontalDivider(color = BorderSubtle)
                        ApprovalDetailRow("Destination Domain", spec.host.ifBlank { "unknown" }, mono = true)
                        HorizontalDivider(color = BorderSubtle)
                        ApprovalDetailRow("Sanitized Target", NetworkAuditTracker.sanitizeDestination(spec.url), mono = true)
                        HorizontalDivider(color = BorderSubtle)
                        ApprovalDetailRow("Operation Type", "${spec.actionType.name} (${spec.httpMethod})")
                        HorizontalDivider(color = BorderSubtle)
                        ApprovalDetailRow("Data-Access Scope", "${spec.channel.name}: ${spec.dataSentSummary}")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAllow,
                enabled = canAllow,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("allow_network_request_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isSensitive) AccentRed else CyanPrimary,
                    contentColor = SurfaceDark
                )
            ) {
                Text(
                    text = if (isSensitive) "Allow Sensitive Request" else "Allow Once",
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("cancel_network_request_button")
                ) {
                    Text(text = "Cancel", color = TextMuted)
                }
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("deny_network_request_button")
                ) {
                    Text(text = "Deny", color = AmberSecondary)
                }
            }
        }
    )
}

@Composable
private fun ApprovalDetailRow(
    label: String,
    value: String,
    mono: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
            color = TextMuted
        )
        Text(
            text = value,
            style = if (mono) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodySmall
            },
            color = TextPrimary
        )
    }
}
