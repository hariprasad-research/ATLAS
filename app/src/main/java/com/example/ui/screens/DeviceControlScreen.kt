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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.example.data.local.entities.DeviceRegistryEntity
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

@Composable
fun DeviceControlScreen(
    uiState: MouseUiState,
    onRegisterThisDevice: () -> Unit,
    onSaveDevice: (name: String, platform: String, role: String, endpoint: String?) -> Unit,
    onToggleTrust: (DeviceRegistryEntity) -> Unit,
    onToggleSyncFlags: (DeviceRegistryEntity, memories: Boolean?, conversations: Boolean?) -> Unit,
    onDeleteDevice: (String) -> Unit,
    onLaunchAccessibilitySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddDialog by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .testTag("device_control_screen")
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Devices, contentDescription = null, tint = AmberSecondary, modifier = Modifier.size(28.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Device Control & Targets",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary
                    )
                    Text(
                        text = "Android permissions, host registration & FULL ACCESS boundaries",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Local Android Device & Permission Boundary Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = SurfaceContainerDark,
                border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "ON-DEVICE TELEMETRY & ANDROID PERMISSIONS",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                        color = CyanPrimary
                    )
                    val tel = uiState.telemetry
                    val perm = uiState.permissionState
                    val effectiveMode = if (perm.isInternetEnabled && perm.internetMode == com.example.security.InternetMode.ASK) {
                        com.example.security.InternetMode.AUTOMATIC
                    } else {
                        perm.internetMode
                    }
                    val remoteAllowed = effectiveMode != com.example.security.InternetMode.OFFLINE_ONLY && perm.allowResearchAggregation
                    val remoteColor = when {
                        !remoteAllowed -> AmberSecondary
                        effectiveMode == com.example.security.InternetMode.ASK -> CyanPrimary
                        else -> AccentGreen
                    }
                    Text(
                        text = if (tel != null) {
                            "Battery: ${tel.batteryPercent}% (${if (tel.isCharging) "Charging" else "Discharging"}) • Free Storage: ${tel.freeStorageMb} MB • Autonomy: ${uiState.operatingMode.name}"
                        } else {
                            "Telemetry loading..."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                    Text(
                        text = when {
                            !remoteAllowed -> "Remote & Bridge Permissions: Local Control Only (Net OFF) • Manage in Settings → Network & Privacy"
                            effectiveMode == com.example.security.InternetMode.ASK -> "Remote & Bridge Permissions: ASK Pre-Flight Approval Required • Settings → Network & Privacy"
                            else -> "Remote & Bridge Permissions: External Bridge AUTO (Sensitive Actions Prompt) • Settings → Network & Privacy"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = remoteColor,
                        modifier = Modifier.testTag("device_control_permission_status")
                    )
                    Text(
                        text = "Honest Capability Boundary: Android screen-automation or remote desktop execution requires explicit Android Accessibility / host agent pairing. ATLAS never simulates unimplemented remote device control.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRegisterThisDevice,
                            modifier = Modifier.testTag("register_local_android_button")
                        ) {
                            Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Register This Phone")
                        }
                        OutlinedButton(
                            onClick = onLaunchAccessibilitySettings,
                            modifier = Modifier.testTag("open_accessibility_settings_button")
                        ) {
                            Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Accessibility")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "REGISTERED DEVICES (${uiState.registeredDevices.size})",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                color = TextMuted
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (uiState.registeredDevices.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No paired devices yet. Register this Android phone or add a desktop host.",
                        color = TextMuted,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(uiState.registeredDevices, key = { it.id }) { device ->
                        DeviceRegistryCard(
                            device = device,
                            onToggleTrust = { onToggleTrust(device) },
                            onToggleSyncMemories = { enabled -> onToggleSyncFlags(device, enabled, null) },
                            onDelete = { onDeleteDevice(device.id) }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showAddDialog = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
                .testTag("add_device_fab"),
            containerColor = CyanPrimary,
            contentColor = SurfaceDark
        ) {
            Icon(Icons.Default.Add, contentDescription = "Register Device")
        }
    }

    if (showAddDialog) {
        AddDeviceDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, platform, role, endpoint ->
                onSaveDevice(name, platform, role, endpoint)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun DeviceRegistryCard(
    device: DeviceRegistryEntity,
    onToggleTrust: () -> Unit,
    onToggleSyncMemories: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val trustColor = when (device.trustStatus) {
        "TRUSTED" -> AccentGreen
        "REVOKED" -> AccentRed
        else -> AmberSecondary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_card_${device.deviceName}"),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceVariantDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.deviceName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary
                    )
                    Text(
                        text = "${device.platform} • ${device.role} • Transfer: ${device.transportType}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanPrimary
                    )
                }
                Surface(
                    color = trustColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, trustColor)
                ) {
                    Text(
                        text = device.trustStatus,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = trustColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            device.endpointAddress?.let { addr ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = addr,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = TextSecondary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Manual Memory Transfer Eligible", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Switch(
                    checked = device.syncMemoriesEnabled,
                    onCheckedChange = onToggleSyncMemories
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onToggleTrust) {
                    Text(if (device.trustStatus == "TRUSTED") "Revoke Trust" else "Authorize Device")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove Device", tint = TextMuted)
                }
            }
        }
    }
}

@Composable
private fun AddDeviceDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, platform: String, role: String, endpoint: String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf("LINUX") }
    var role by remember { mutableStateOf("FULL_ACCESS_TARGET") }
    var endpoint by remember { mutableStateOf("") }

    val platforms = listOf("ANDROID", "WINDOWS", "LINUX", "MACOS")
    val roles = listOf("LOCAL_CLIENT", "INFERENCE_HOST", "FULL_ACCESS_TARGET")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Register Control Target", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Device Name") },
                    placeholder = { Text("e.g. Workstation Linux") },
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(platforms) { p ->
                        val selected = platform == p
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { platform = p },
                            color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                        ) {
                            Text(p, fontSize = 11.sp, color = if (selected) CyanPrimary else TextSecondary, modifier = Modifier.padding(6.dp))
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(roles) { r ->
                        val selected = role == r
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { role = r },
                            color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                        ) {
                            Text(r, fontSize = 11.sp, color = if (selected) CyanPrimary else TextSecondary, modifier = Modifier.padding(6.dp))
                        }
                    }
                }
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("Host Address / Bridge URL (Optional)") },
                    placeholder = { Text("http://192.168.1.50:9000") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, platform, role, endpoint) },
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = SurfaceDark)
            ) {
                Text("Register", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
        },
        containerColor = SurfaceDark
    )
}
