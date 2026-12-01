package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.security.ChangeLifecycleStatus
import com.example.security.CoreChangeRequest
import com.example.security.CoreComponentManifest
import com.example.security.CoreGovernanceSnapshot
import com.example.security.CoreLayer
import com.example.security.IntegrityStatus
import com.example.security.RequestSource
import com.example.security.RiskLevel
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class GovernanceTab(val label: String) {
    HARD_CORE("Hard Core"),
    SOFT_CORE("Soft Core"),
    PENDING("Pending"),
    HISTORY("History")
}

@Composable
fun CoreGovernanceScreen(
    snapshot: CoreGovernanceSnapshot,
    onVerifyIntegrity: () -> Unit,
    onProposeChange: (
        targetComponentId: String,
        proposedVersion: String,
        proposedConfigJson: String,
        reason: String,
        requiredPermissions: List<String>,
        riskLevel: RiskLevel
    ) -> Unit,
    onApproveChange: (requestId: String) -> Unit,
    onRejectChange: (requestId: String, reason: String) -> Unit,
    onRollbackComponent: (componentId: String) -> Unit,
    onEngageEmergencyStop: (reason: String) -> Unit,
    onReleaseEmergencyStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableStateOf(GovernanceTab.HARD_CORE) }
    var proposeTarget by remember { mutableStateOf<CoreComponentManifest?>(null) }
    var showEmergencyDialog by remember { mutableStateOf(false) }

    val timeFormat = remember { SimpleDateFormat("MMM dd, HH:mm:ss", Locale.US) }
    val hardCoreList = snapshot.hardCoreComponents
    val softCoreList = snapshot.softCoreComponents
    val pendingList = snapshot.pendingRequests
    val historyList = snapshot.historyRequests
    val eStop = snapshot.emergencyStop

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp)
            .testTag("core_governance_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.AdminPanelSettings,
                    contentDescription = "ATLAS Hard Core and Soft Core Governance",
                    tint = CyanPrimary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ATLAS Core Governance",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary
                    )
                    Text(
                        text = "Hard Core protection, Soft Core change control & recovery",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }

        // Tamper / Integrity Alert Banner (if any)
        snapshot.integrityAlertMessage?.let { alert ->
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("core_integrity_alert_banner"),
                    shape = RoundedCornerShape(12.dp),
                    color = AccentRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.5.dp, AccentRed)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Integrity Alert",
                            tint = AccentRed,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "INTEGRITY VERIFICATION ALERT",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = AccentRed
                            )
                            Text(
                                text = alert,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }
        }

        // Emergency Stop Banner / Control Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("emergency_stop_card"),
                shape = RoundedCornerShape(14.dp),
                color = if (eStop.isEngaged) AccentRed.copy(alpha = 0.16f) else SurfaceVariantDark,
                border = BorderStroke(1.dp, if (eStop.isEngaged) AccentRed else BorderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = Icons.Default.PowerSettingsNew,
                                contentDescription = "Emergency Stop Status",
                                tint = if (eStop.isEngaged) AccentRed else AmberSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (eStop.isEngaged) "EMERGENCY STOP ENGAGED" else "Emergency Stop Control",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (eStop.isEngaged) AccentRed else TextPrimary
                                )
                                Text(
                                    text = if (eStop.isEngaged) {
                                        "All network requests, autonomy actions & inference halted (${eStop.reason ?: "Owner engaged"})"
                                    } else {
                                        "Immediately halts network, autonomy actions, research & GGUF generation"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (eStop.isEngaged) {
                            Button(
                                onClick = onReleaseEmergencyStop,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("emergency_stop_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentGreen,
                                    contentColor = SurfaceDark
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Owner Release Stop", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        } else {
                            Button(
                                onClick = { showEmergencyDialog = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("emergency_stop_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentRed,
                                    contentColor = TextPrimary
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Engage Emergency Stop", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }

                        OutlinedButton(
                            onClick = onVerifyIntegrity,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("verify_integrity_button"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Verify Integrity", fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Live Governance Telemetry Overview Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("core_governance_status_card"),
                shape = RoundedCornerShape(14.dp),
                color = SurfaceContainerDark,
                border = BorderStroke(1.dp, BorderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "CORE STATUS & RECOVERY TELEMETRY",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        ),
                        color = CyanPrimary
                    )
                    HorizontalDivider(color = BorderSubtle)

                    val hcStatusText = if (snapshot.hardCoreTamperedCount == 0 && hardCoreList.isNotEmpty()) {
                        "LOCKED • ${snapshot.hardCoreVerifiedCount}/${hardCoreList.size} Verified"
                    } else {
                        "ALERT • ${snapshot.hardCoreTamperedCount} Tampered"
                    }
                    GovernanceTelemetryRow(
                        label = "Hard Core Status",
                        value = hcStatusText,
                        valueColor = if (snapshot.hardCoreTamperedCount == 0) AccentGreen else AccentRed,
                        testTag = "core_hard_status_text"
                    )

                    val scStatusText = "CONTROLLED • ${snapshot.softCoreVerifiedCount}/${softCoreList.size} Verified"
                    GovernanceTelemetryRow(
                        label = "Soft Core Status",
                        value = scStatusText,
                        valueColor = CyanPrimary,
                        testTag = "core_soft_status_text"
                    )

                    val integrityLabel = if (snapshot.integrityAlertMessage == null) {
                        "HMAC-SHA256 Validated (Keystore Bound)"
                    } else {
                        "Integrity Mismatch Detected"
                    }
                    GovernanceTelemetryRow(
                        label = "Integrity Proof",
                        value = integrityLabel,
                        valueColor = if (snapshot.integrityAlertMessage == null) AccentGreen else AccentRed,
                        testTag = "core_integrity_summary_text"
                    )

                    GovernanceTelemetryRow(
                        label = "Recovery / Rollback",
                        value = "${snapshot.recoverableCount} snapshot(s) ready • ${pendingList.size} pending",
                        valueColor = VioletTertiary,
                        testTag = "core_recovery_summary_text"
                    )

                    if (snapshot.lastIntegrityCheckAt > 0L) {
                        GovernanceTelemetryRow(
                            label = "Last Verified",
                            value = timeFormat.format(Date(snapshot.lastIntegrityCheckAt)),
                            valueColor = TextSecondary
                        )
                    }
                }
            }
        }

        // Section Tabs + Propose Change CTA
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GovernanceTab.entries.forEach { tab ->
                    val selected = selectedTab == tab
                    val countSuffix = when (tab) {
                        GovernanceTab.HARD_CORE -> " (${hardCoreList.size})"
                        GovernanceTab.SOFT_CORE -> " (${softCoreList.size})"
                        GovernanceTab.PENDING -> if (pendingList.isNotEmpty()) " (${pendingList.size})" else ""
                        GovernanceTab.HISTORY -> if (historyList.isNotEmpty()) " (${historyList.size})" else ""
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selectedTab = tab }
                            .testTag("core_tab_${tab.name}"),
                        color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                        border = BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                            Text(
                                text = tab.label + countSuffix,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                ),
                                color = if (selected) CyanPrimary else TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Tab Body
        when (selectedTab) {
            GovernanceTab.HARD_CORE -> {
                item {
                    Text(
                        text = "PROTECTED HARD CORE (${hardCoreList.size}) — Owner Authorization Mandatory",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                        color = AmberSecondary
                    )
                }
                items(hardCoreList, key = { it.componentId }) { manifest ->
                    ComponentManifestCard(
                        manifest = manifest,
                        onProposeChange = { proposeTarget = manifest },
                        onRollback = { onRollbackComponent(manifest.componentId) }
                    )
                }
            }

            GovernanceTab.SOFT_CORE -> {
                item {
                    Text(
                        text = "CONTROLLED SOFT CORE (${softCoreList.size}) — Validated & Rollback-Protected",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                        color = CyanPrimary
                    )
                }
                items(softCoreList, key = { it.componentId }) { manifest ->
                    ComponentManifestCard(
                        manifest = manifest,
                        onProposeChange = { proposeTarget = manifest },
                        onRollback = { onRollbackComponent(manifest.componentId) }
                    )
                }
            }

            GovernanceTab.PENDING -> {
                if (pendingList.isEmpty()) {
                    item {
                        EmptyGovernancePlaceholder(
                            title = "No Pending Change Requests",
                            subtitle = "Select any Soft Core or Hard Core component to propose a validated, owner-approved change."
                        )
                    }
                } else {
                    items(pendingList, key = { it.requestId }) { request ->
                        ChangeRequestCard(
                            request = request,
                            timeFormat = timeFormat,
                            onApprove = { onApproveChange(request.requestId) },
                            onReject = { onRejectChange(request.requestId, "Rejected by Owner in Core Governance") }
                        )
                    }
                }
            }

            GovernanceTab.HISTORY -> {
                if (historyList.isEmpty()) {
                    item {
                        EmptyGovernancePlaceholder(
                            title = "No Change History Yet",
                            subtitle = "Approved updates, rejections, and rollbacks with audit references appear here."
                        )
                    }
                } else {
                    items(historyList, key = { it.requestId }) { request ->
                        ChangeRequestCard(
                            request = request,
                            timeFormat = timeFormat,
                            onApprove = {},
                            onReject = {}
                        )
                    }
                }
            }
        }
    }

    // Owner Propose Change Dialog
    proposeTarget?.let { target ->
        ProposeChangeDialog(
            manifest = target,
            onDismiss = { proposeTarget = null },
            onSubmit = { version, configJson, reason, perms, risk ->
                onProposeChange(target.componentId, version, configJson, reason, perms, risk)
                proposeTarget = null
                selectedTab = GovernanceTab.PENDING
            }
        )
    }

    // Emergency Stop Confirmation Dialog
    if (showEmergencyDialog) {
        var reasonText by remember { mutableStateOf("Owner-initiated safety halt") }
        AlertDialog(
            onDismissRequest = { showEmergencyDialog = false },
            containerColor = SurfaceDark,
            icon = {
                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = AccentRed)
            },
            title = {
                Text("Engage Global Emergency Stop?", color = TextPrimary, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Immediately halts active AI generation, research, outbound network authorization, and autonomy execution until explicitly released by you.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = reasonText,
                        onValueChange = { reasonText = it },
                        label = { Text("Reason") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onEngageEmergencyStop(reasonText)
                        showEmergencyDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = TextPrimary)
                ) {
                    Text("Engage Stop", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmergencyDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun ComponentManifestCard(
    manifest: CoreComponentManifest,
    onProposeChange: () -> Unit,
    onRollback: () -> Unit
) {
    val isHard = manifest.classification == CoreLayer.HARD_CORE
    val integrityColor = when (manifest.integrityStatus) {
        IntegrityStatus.VERIFIED -> AccentGreen
        IntegrityStatus.RECOVERED -> VioletTertiary
        IntegrityStatus.MODIFIED_BY_CHANGE -> CyanPrimary
        IntegrityStatus.TAMPERED_OR_INVALID -> AccentRed
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("manifest_card_${manifest.componentId}"),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceVariantDark,
        border = BorderStroke(
            1.dp,
            if (manifest.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID) AccentRed else BorderSubtle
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
                        imageVector = if (isHard) Icons.Default.Lock else Icons.Default.Tune,
                        contentDescription = if (isHard) "Protected Hard Core" else "Editable Soft Core",
                        tint = if (isHard) AmberSecondary else CyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = manifest.name,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = TextPrimary
                        )
                        Text(
                            text = "${manifest.domainCategory} • v${manifest.currentVersion}" +
                                (manifest.previousVersion?.let { " (prev v$it)" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(integrityColor.copy(alpha = 0.18f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = manifest.integrityStatus.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = integrityColor
                    )
                }
            }

            Text(
                text = manifest.description,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            Text(
                text = "Permissions: ${manifest.declaredPermissions.joinToString(", ").ifBlank { "None" }}",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
            if (manifest.declaredDependencies.isNotEmpty()) {
                Text(
                    text = "Dependencies: ${manifest.declaredDependencies.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }
            Text(
                text = "SHA-256: ${manifest.configSha256.take(12)}... • Protected: ${!manifest.isEditable}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                color = TextMuted
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onProposeChange,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("propose_btn_${manifest.componentId}"),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (isHard) "Propose Owner Change" else "Propose Update", fontSize = 12.sp)
                }

                if (manifest.hasRollbackAvailable()) {
                    OutlinedButton(
                        onClick = onRollback,
                        modifier = Modifier
                            .weight(0.9f)
                            .heightIn(min = 48.dp)
                            .testTag("rollback_btn_${manifest.componentId}"),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, AmberSecondary)
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, tint = AmberSecondary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Rollback v${manifest.previousVersion}", color = AmberSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeRequestCard(
    request: CoreChangeRequest,
    timeFormat: SimpleDateFormat,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val statusColor = when (request.executionStatus) {
        ChangeLifecycleStatus.VERIFIED, ChangeLifecycleStatus.APPROVED, ChangeLifecycleStatus.APPLIED -> AccentGreen
        ChangeLifecycleStatus.AWAITING_OWNER_APPROVAL, ChangeLifecycleStatus.VALIDATED -> AmberSecondary
        ChangeLifecycleStatus.ROLLED_BACK -> VioletTertiary
        ChangeLifecycleStatus.REJECTED, ChangeLifecycleStatus.FAILED -> AccentRed
        else -> CyanPrimary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(
                if (request.isPending) "pending_req_${request.requestId}"
                else "history_req_${request.requestId}"
            ),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceContainerDark,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${request.targetComponentName} (${request.currentVersion} → ${request.proposedVersion})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary
                    )
                    Text(
                        text = "${request.classification.label} • Risk: ${request.riskLevel.label} • Source: ${request.source.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(statusColor.copy(alpha = 0.18f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = request.executionStatus.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = statusColor
                    )
                }
            }

            Text(
                text = "Reason: ${request.reason}",
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary
            )
            Text(
                text = "Validation: ${request.validationStatus} — ${request.validationNotes}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Text(
                text = "Owner Approval: ${request.ownerApprovalStatus} • Updated: ${timeFormat.format(Date(request.updatedAt))}",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
            request.auditReferenceId?.let { auditId ->
                Text(
                    text = "Audit Ref: ${auditId.take(12)}...",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    color = TextMuted
                )
            }

            if (request.isPending) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onApprove,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("approve_req_${request.requestId}"),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = SurfaceDark),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Owner Approve", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onReject,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("reject_req_${request.requestId}"),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, AccentRed)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = AccentRed, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reject", color = AccentRed, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProposeChangeDialog(
    manifest: CoreComponentManifest,
    onDismiss: () -> Unit,
    onSubmit: (
        proposedVersion: String,
        proposedConfigJson: String,
        reason: String,
        requiredPermissions: List<String>,
        riskLevel: RiskLevel
    ) -> Unit
) {
    val defaultNextVersion = remember(manifest.currentVersion) {
        val parts = manifest.currentVersion.split(".")
        if (parts.size == 3) {
            val patch = (parts[2].toIntOrNull() ?: 0) + 1
            "${parts[0]}.${parts[1]}.$patch"
        } else {
            "1.0.1"
        }
    }
    var version by remember { mutableStateOf(defaultNextVersion) }
    var configJson by remember { mutableStateOf(manifest.configSnapshotJson) }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceDark,
        title = {
            Text(
                text = "Propose ${manifest.classification.label} Change",
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .testTag("propose_change_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Target: ${manifest.name} (v${manifest.currentVersion}). All changes pass classification, validation, and explicit Owner approval.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = version,
                    onValueChange = { version = it },
                    label = { Text("Proposed SemVer (e.g. 1.0.1)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("propose_version_input")
                )
                OutlinedTextField(
                    value = configJson,
                    onValueChange = { configJson = it },
                    label = { Text("Configuration JSON") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("propose_config_input")
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Justification / Change Reason") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("propose_reason_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val risk = if (manifest.classification == CoreLayer.HARD_CORE) RiskLevel.CRITICAL else RiskLevel.MEDIUM
                    onSubmit(version, configJson, reason, manifest.declaredPermissions, risk)
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("submit_proposal_button"),
                colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = SurfaceDark)
            ) {
                Text("Validate & Queue", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun GovernanceTelemetryRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    testTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            color = valueColor,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
}

@Composable
private fun EmptyGovernancePlaceholder(title: String, subtitle: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceContainerDark,
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}
