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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.security.InternetMode
import com.example.ui.InteractionMode
import com.example.ui.MouseScreen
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
import org.json.JSONObject
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: MouseUiState,
    onSelectInteractionMode: (InteractionMode) -> Unit,
    onSetPreference: (key: String, value: String, valueType: String, scope: String) -> Unit,
    onLoadCoreModel: () -> Unit = {},
    onUnloadCoreModel: () -> Unit = {},
    onReverifyCoreModel: () -> Unit = {},
    onRecheckCoreModel: () -> Unit = {},
    onRefreshHardware: () -> Unit = {},
    onToggleAutoLoad: (Boolean) -> Unit = {},
    onToggleMasterInternet: (Boolean) -> Unit = {},
    onSelectInternetMode: (InternetMode) -> Unit = { mode ->
        onToggleMasterInternet(mode == InternetMode.AUTOMATIC)
    },
    onToggleSubPermission: (onlineAi: Boolean?, webSearch: Boolean?, research: Boolean?) -> Unit = { _, _, _ -> },
    onNavigate: (MouseScreen) -> Unit,
    modifier: Modifier = Modifier
) {
    val showConfidence = uiState.appPreferences.firstOrNull { it.prefKey == "show_confidence_badges" }?.prefValue != "false"
    val voiceAutoSpeak = uiState.appPreferences.firstOrNull { it.prefKey == "voice_auto_speak" }?.prefValue == "true"
    val model = uiState.builtInModel
    val audit = uiState.hardwareAudit
    val metrics = uiState.activeModelMetrics

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("settings_screen")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Settings, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(28.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary
                )
                Text(
                    text = "ATLAS Core AI runtime, hardware & unified preferences",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Embedded ATLAS CORE Section (replaces obsolete Provider & Model Catalog screens)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ATLAS CORE",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                color = CyanPrimary
            )
            IconButton(onClick = onRefreshHardware, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh Hardware", tint = CyanPrimary, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(modifier = Modifier.height(6.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("atlas_core_settings_card"),
            shape = RoundedCornerShape(14.dp),
            color = SurfaceVariantDark,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                when (model.status) {
                    ModelRuntimeStatus.LOADED_ACTIVE, ModelRuntimeStatus.ACTIVELY_GENERATING -> CyanPrimary
                    ModelRuntimeStatus.ERROR -> AccentRed
                    else -> BorderSubtle
                }
            )
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Memory, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = model.name,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = TextPrimary
                            )
                            Text(
                                text = "Built-In Local GGUF (${model.quantization} • ${model.parameterCount} • ${model.license})",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }

                    val (badgeText, badgeColor) = when (model.status) {
                        ModelRuntimeStatus.LOADED_ACTIVE -> "NEURAL ACTIVE" to AccentGreen
                        ModelRuntimeStatus.ACTIVELY_GENERATING -> "GENERATING" to CyanPrimary
                        ModelRuntimeStatus.LOADING -> "LOADING" to AmberSecondary
                        ModelRuntimeStatus.VERIFYING -> "VERIFYING" to CyanPrimary
                        ModelRuntimeStatus.PROVISIONING -> "PROVISIONING" to AmberSecondary
                        ModelRuntimeStatus.READY_STANDBY -> "READY" to VioletTertiary
                        ModelRuntimeStatus.UNAVAILABLE_DEGRADED -> "UNAVAILABLE" to AmberSecondary
                        ModelRuntimeStatus.ERROR -> "ERROR" to AccentRed
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeColor.copy(alpha = 0.2f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("atlas_core_status_badge")
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                            color = badgeColor
                        )
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                CoreTelemetryRow(
                    label = "Inference Isolation",
                    value = "100% On-Device (Zero Cloud AI)"
                )
                val expectedMb = model.fileSizeBytes / (1024 * 1024)
                val weightPackageLabel = when {
                    model.ggufVersion != null ->
                        "${model.provisionedBytes / (1024 * 1024)} MB • GGUF v${model.ggufVersion} (${model.tensorCount ?: 0} tensors)"
                    model.provisionedBytes > 0L ->
                        "${model.provisionedBytes / (1024 * 1024)} MB • Invalid GGUF Header"
                    model.deliveryMethod != null ->
                        "Bundled ($expectedMb MB GGUF • Pending Extract)"
                    else ->
                        "Unavailable (Expected $expectedMb MB GGUF)"
                }
                CoreTelemetryRow(
                    label = "Weight Package",
                    value = weightPackageLabel
                )
                CoreTelemetryRow(
                    label = "Delivery Source",
                    value = model.deliveryMethod?.label ?: "APK / PAD (Absent)"
                )
                val resolvedDiagnosticCategory = when (model.status) {
                    ModelRuntimeStatus.PROVISIONING -> com.example.ai.runtime.ModelDiagnosticCategory.EXTRACTION_IN_PROGRESS
                    ModelRuntimeStatus.VERIFYING -> com.example.ai.runtime.ModelDiagnosticCategory.VERIFICATION_IN_PROGRESS
                    ModelRuntimeStatus.LOADED_ACTIVE,
                    ModelRuntimeStatus.ACTIVELY_GENERATING -> com.example.ai.runtime.ModelDiagnosticCategory.NEURAL_ACTIVE
                    ModelRuntimeStatus.LOADING -> com.example.ai.runtime.ModelDiagnosticCategory.READY_STANDBY_DISK
                    else -> model.diagnosticCategory
                }
                CoreTelemetryRow(
                    label = "Diagnostic State",
                    value = resolvedDiagnosticCategory.label
                )
                CoreTelemetryRow(
                    label = "App Build",
                    value = "v${model.appVersionName} (vc${model.appVersionCode}) • ${model.buildCommitSha.take(7)}"
                )
                CoreTelemetryRow(
                    label = "Model Manifest",
                    value = "v${model.manifestVersion} • ${model.probedAssetPath}"
                )
                CoreTelemetryRow(
                    label = "Asset Source",
                    value = model.activeSourceImpl.ifBlank { "HybridModelAssetSource" }
                )
                CoreTelemetryRow(
                    label = "Verified Revision",
                    value = "${model.sourceRepository.substringAfter("/")} @ ${model.immutableCommit.take(7)}"
                )
                val aiConfigManifest = uiState.coreGovernance.manifests.firstOrNull { it.componentId == "sc_ai_model_config" }
                val (cfgCtx, cfgMaxTok, cfgTemp) = androidx.compose.runtime.remember(aiConfigManifest?.configSnapshotJson) {
                    try {
                        val json = aiConfigManifest?.configSnapshotJson?.let { JSONObject(it) }
                        Triple(
                            json?.optInt("contextSize", 2048) ?: 2048,
                            json?.optInt("maxTokens", 256) ?: 256,
                            json?.optDouble("temperature", 0.7)?.toFloat() ?: 0.7f
                        )
                    } catch (_: Exception) {
                        Triple(2048, 256, 0.7f)
                    }
                }
                CoreTelemetryRow(
                    label = "Inference Config",
                    value = "ctx $cfgCtx • max $cfgMaxTok tok • temp ${"%.1f".format(Locale.US, cfgTemp)}"
                )
                if (model.actualSha256 != null) {
                    CoreTelemetryRow(
                        label = "SHA-256 Integrity",
                        value = if (model.isChecksumVerified == true) "Verified (${model.actualSha256.take(10)}...)" else "Mismatch"
                    )
                }
                if (audit != null) {
                    CoreTelemetryRow(
                        label = "Device Hardware",
                        value = "${audit.primaryAbi} • ${audit.cpuCores} cores • ${audit.availRamMb}/${audit.totalRamMb} MB RAM"
                    )
                }
                if ((model.measuredLoadTimeMs ?: 0L) > 0L) {
                    CoreTelemetryRow(
                        label = "Load & Memory",
                        value = "${model.measuredLoadTimeMs} ms (+${model.measuredMemoryIncreaseMb ?: 0} MB PSS)"
                    )
                }
                if ((metrics?.tokensPerSecond ?: 0.0) > 0.0) {
                    CoreTelemetryRow(
                        label = "Last Throughput",
                        value = "%.1f tok/s (TTFT %d ms)".format(metrics?.tokensPerSecond ?: 0.0, metrics?.timeToFirstTokenMs ?: 0L)
                    )
                }

                model.discoveryDetail?.takeIf { it.isNotBlank() }?.let { trace ->
                    Text(
                        text = "Probe Trace: $trace",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                        color = TextMuted,
                        modifier = Modifier.testTag("atlas_core_discovery_trace")
                    )
                }

                model.lastError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (model.status == ModelRuntimeStatus.ERROR) AccentRed else AmberSecondary,
                        modifier = Modifier.testTag("atlas_core_diagnostic_error")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Load Core Model on Launch", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                        Text("Prepares neural runtime automatically when RAM permits", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                    Switch(
                        checked = uiState.autoLoadCoreModel,
                        onCheckedChange = onToggleAutoLoad,
                        modifier = Modifier.testTag("auto_load_core_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = onRecheckCoreModel,
                        modifier = Modifier.weight(0.95f).testTag("recheck_core_button"),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Recheck", fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = onReverifyCoreModel,
                        modifier = Modifier.weight(0.95f).testTag("reverify_core_button"),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Verify", fontSize = 11.sp)
                    }

                    val isLoaded = model.status == ModelRuntimeStatus.LOADED_ACTIVE || model.status == ModelRuntimeStatus.ACTIVELY_GENERATING
                    val isBusy = model.status == ModelRuntimeStatus.LOADING ||
                        model.status == ModelRuntimeStatus.PROVISIONING ||
                        model.status == ModelRuntimeStatus.VERIFYING
                    if (isBusy) {
                        val busyLabel = when (model.status) {
                            ModelRuntimeStatus.PROVISIONING -> "Provisioning..."
                            ModelRuntimeStatus.VERIFYING -> "Verifying..."
                            else -> "Loading..."
                        }
                        Button(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.weight(1.4f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = CyanPrimary)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(busyLabel, fontSize = 12.sp)
                        }
                    } else if (isLoaded) {
                        Button(
                            onClick = onUnloadCoreModel,
                            modifier = Modifier.weight(1.4f).testTag("unload_core_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = AmberSecondary, contentColor = SurfaceDark),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Unload RAM", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = onLoadCoreModel,
                            modifier = Modifier.weight(1.4f).testTag("load_core_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = SurfaceDark),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Load Model", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Embedded NETWORK & PRIVACY Section (ASK / AUTOMATIC / OFFLINE_ONLY + Audit)
        NetworkAndPrivacySection(
            uiState = uiState,
            onToggleMaster = onToggleMasterInternet,
            onSelectMode = onSelectInternetMode,
            onToggleSub = onToggleSubPermission
        )

        Spacer(modifier = Modifier.height(18.dp))

        // Default Interaction Mode
        Text(
            text = "ACTIVE INTERACTION MODE",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            color = TextMuted
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            InteractionMode.entries.forEach { mode ->
                val selected = uiState.interactionMode == mode
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectInteractionMode(mode) },
                    color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) CyanPrimary else TextSecondary,
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = "PREFERENCES (ROOM PERSISTED)",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            color = TextMuted
        )
        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = SurfaceVariantDark,
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show Provenance & Confidence Badges", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text("Displays verified sources and confidence scores", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                    Switch(
                        checked = showConfidence,
                        onCheckedChange = { onSetPreference("show_confidence_badges", it.toString(), "BOOLEAN", "UI") }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Voice Reply Readiness", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text("Enables quick read-aloud preference", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                    Switch(
                        checked = voiceAutoSpeak,
                        onCheckedChange = { onSetPreference("voice_auto_speak", it.toString(), "BOOLEAN", "UI") }
                    )
                }

                Column {
                    Text("Cross-Device Synchronization Policy", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(
                        "MANUAL ONLY — No automatic background cloud sync is enabled.",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = "SYSTEM MODULES",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            color = TextMuted
        )
        Spacer(modifier = Modifier.height(8.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsLinkRow("Hard Core & Soft Core", "Integrity proof, change control & Emergency Stop", Icons.Default.AdminPanelSettings) {
                onNavigate(MouseScreen.CORE_GOVERNANCE)
            }
            SettingsLinkRow("Device Actions & Autonomy", "Controlled, Intelligent, Autonomous rules", Icons.Default.Security) {
                onNavigate(MouseScreen.AUTONOMY)
            }
            SettingsLinkRow("Backup & Restore", "Portable JSON archive export & restore", Icons.Default.Backup) {
                onNavigate(MouseScreen.BACKUP_RESTORE)
            }
            SettingsLinkRow("About ATLAS", "Self-contained core architecture & principles", Icons.Default.Info) {
                onNavigate(MouseScreen.ABOUT)
            }
        }
    }
}

@Composable
private fun NetworkAndPrivacySection(
    uiState: MouseUiState,
    onToggleMaster: (Boolean) -> Unit,
    onSelectMode: (InternetMode) -> Unit,
    onToggleSub: (onlineAi: Boolean?, webSearch: Boolean?, research: Boolean?) -> Unit
) {
    val perm = uiState.permissionState
    val mode = if (perm.isInternetEnabled && perm.internetMode == InternetMode.ASK) {
        InternetMode.AUTOMATIC
    } else {
        perm.internetMode
    }
    val isMasterAutoOn = mode == InternetMode.AUTOMATIC
    val isNotOffline = mode != InternetMode.OFFLINE_ONLY
    val accentColor = when (mode) {
        InternetMode.ASK -> CyanPrimary
        InternetMode.AUTOMATIC -> AccentGreen
        InternetMode.OFFLINE_ONLY -> AmberSecondary
    }
    val dateFormat = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_network_privacy_section")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "NETWORK & PRIVACY (ASK / AUTO / OFFLINE)",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                color = accentColor
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("master_internet_card"),
            shape = RoundedCornerShape(14.dp),
            color = accentColor.copy(alpha = 0.08f),
            border = androidx.compose.foundation.BorderStroke(1.dp, accentColor)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = if (isNotOffline) Icons.Default.Public else Icons.Default.PublicOff,
                            contentDescription = "Network Permission Status",
                            tint = accentColor,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "POLICY MODE: ${mode.label}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = accentColor,
                                modifier = Modifier.testTag("network_policy_mode_title")
                            )
                            Text(
                                text = mode.summary,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }

                    Switch(
                        checked = isMasterAutoOn,
                        onCheckedChange = onToggleMaster,
                        modifier = Modifier.testTag("master_internet_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AccentGreen,
                            checkedTrackColor = AccentGreen.copy(alpha = 0.3f),
                            uncheckedThumbColor = AmberSecondary,
                            uncheckedTrackColor = SurfaceContainerDark
                        )
                    )
                }

                // 3-Mode Selector Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    InternetMode.entries.forEach { option ->
                        val selected = mode == option
                        val optColor = when (option) {
                            InternetMode.ASK -> CyanPrimary
                            InternetMode.AUTOMATIC -> AccentGreen
                            InternetMode.OFFLINE_ONLY -> AmberSecondary
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectMode(option) }
                                .testTag("internet_mode_${option.name}"),
                            color = if (selected) optColor.copy(alpha = 0.2f) else SurfaceContainerDark,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) optColor else BorderSubtle)
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                ),
                                color = if (selected) optColor else TextSecondary,
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "Security Guarantee: Approvals are single-request only. Sensitive uploads, files, memories, or Keystore credentials always require separate explicit confirmation.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )

                HorizontalDivider(color = BorderSubtle)

                NetworkPermissionToggleRow(
                    title = "REST API & External Channel Probes",
                    subtitle = if (mode == InternetMode.ASK) "ASK confirmation prompted before each API call" else "Authorizes configured API channel connectivity",
                    enabled = isNotOffline && perm.allowOnlineAi,
                    isMasterOn = isNotOffline,
                    onToggle = { onToggleSub(!perm.allowOnlineAi, null, null) },
                    testTag = "sub_online_ai_switch"
                )
                HorizontalDivider(color = BorderSubtle)
                NetworkPermissionToggleRow(
                    title = "Web Access & Live Research",
                    subtitle = if (mode == InternetMode.ASK) "ASK confirmation prompted before live web search" else "Authorizes Search mode external web retrieval",
                    enabled = isNotOffline && perm.allowWebSearch,
                    isMasterOn = isNotOffline,
                    onToggle = { onToggleSub(null, !perm.allowWebSearch, null) },
                    testTag = "sub_web_search_switch"
                )
                HorizontalDivider(color = BorderSubtle)
                NetworkPermissionToggleRow(
                    title = "External MCP & Host Bridges",
                    subtitle = if (mode == InternetMode.ASK) "ASK confirmation prompted before MCP/bridge calls" else "Authorizes external MCP endpoints and remote device bridges",
                    enabled = isNotOffline && perm.allowResearchAggregation,
                    isMasterOn = isNotOffline,
                    onToggle = { onToggleSub(null, null, !perm.allowResearchAggregation) },
                    testTag = "sub_research_switch"
                )

                HorizontalDivider(color = BorderSubtle)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_network_audit_summary"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "NETWORK & SECURITY AUDIT (${uiState.networkAuditEvents.size} live • ${uiState.auditLogs.size} persisted)",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = TextMuted
                    )
                    if (uiState.networkAuditEvents.isEmpty()) {
                        Text(
                            text = "No live network probe events recorded this session.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    } else {
                        uiState.networkAuditEvents.take(5).forEach { event ->
                            Text(
                                text = "${dateFormat.format(java.util.Date(event.timestamp))} • [${event.internetMode}/${event.approvalDecision}] ${event.caller} → ${event.destination} (${event.durationMs}ms, ${event.bytesTransferred}B)",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                                color = if (event.wasBlocked) AmberSecondary else AccentGreen
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkPermissionToggleRow(
    title: String,
    subtitle: String,
    enabled: Boolean,
    isMasterOn: Boolean,
    onToggle: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = if (isMasterOn) TextPrimary else TextMuted
            )
            Text(
                text = if (!isMasterOn) "Locked in OFFLINE ONLY mode until policy is switched to ASK or AUTOMATIC" else subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = { if (isMasterOn) onToggle() },
            enabled = isMasterOn,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun CoreTelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium
            ),
            color = TextPrimary,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
private fun SettingsLinkRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        color = SurfaceContainerDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextMuted)
        }
    }
}
