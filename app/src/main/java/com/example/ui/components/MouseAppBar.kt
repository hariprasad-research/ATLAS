package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.security.InternetMode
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
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VioletTertiary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MouseAppBar(
    uiState: MouseUiState,
    showMenuButton: Boolean = true,
    onMenuClick: () -> Unit,
    onLogoClick: () -> Unit = {},
    onToggleInternet: (Boolean) -> Unit,
    onSelectInternetMode: (InternetMode) -> Unit = { mode ->
        onToggleInternet(mode == InternetMode.AUTOMATIC)
    },
    modifier: Modifier = Modifier
) {
    var showModeDialog by remember { mutableStateOf(false) }

    val coreLabel = when (uiState.builtInModel.status) {
        ModelRuntimeStatus.LOADED_ACTIVE, ModelRuntimeStatus.ACTIVELY_GENERATING -> "ATLAS Core Neural"
        ModelRuntimeStatus.LOADING, ModelRuntimeStatus.PROVISIONING -> "ATLAS Core Initializing"
        else -> "ATLAS Core Local"
    }

    val screenSubtitle = when (uiState.currentScreen) {
        MouseScreen.CHAT -> "$coreLabel • ${uiState.interactionMode.label}"
        MouseScreen.PERSONAL_PROFILE -> "Personal Knowledge Profile (Read-Only)"
        MouseScreen.MEMORY -> "Personal Memory Vault"
        MouseScreen.KNOWLEDGE -> "Knowledge Base"
        MouseScreen.RESEARCH -> "ASK-Gated Research Lab"
        MouseScreen.CONNECTIONS -> "Connections & Tool Registry"
        MouseScreen.DEVICE_CONTROL -> "Device Control & Targets"
        MouseScreen.FILES_ATTACHMENTS -> "Files & Attachments"
        MouseScreen.AUTONOMY -> "Device Actions & Autonomy"
        MouseScreen.CORE_GOVERNANCE -> "Hard Core & Soft Core Governance"
        MouseScreen.ACTIVITY_LOGS -> "Activity & Execution Logs"
        MouseScreen.BACKUP_RESTORE -> "Backup & Restore"
        MouseScreen.SETTINGS -> "Settings & ATLAS Core"
        MouseScreen.ABOUT -> "About ATLAS"
    }

    val netMode = uiState.permissionState.internetMode
    val (modeBadgeLabel, modeBadgeColor, modeIcon) = when (netMode) {
        InternetMode.ASK -> Triple("NET ASK", CyanPrimary, Icons.Default.Shield)
        InternetMode.AUTOMATIC -> Triple("NET AUTO", AccentGreen, Icons.Default.Public)
        InternetMode.OFFLINE_ONLY -> Triple("NET OFF", AmberSecondary, Icons.Default.PublicOff)
    }

    TopAppBar(
        modifier = modifier.testTag("mouse_app_bar"),
        title = {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onLogoClick() }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("appbar_atlas_logo_profile")
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "ATLAS",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 2.sp
                        ),
                        color = CyanPrimary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = "Open Personal Knowledge Profile",
                        tint = VioletTertiary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(BorderSubtle)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "LOCAL AI",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = CyanPrimary
                        )
                    }
                }
                Text(
                    text = screenSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        },
        navigationIcon = {
            if (showMenuButton) {
                IconButton(
                    onClick = onMenuClick,
                    modifier = Modifier.testTag("drawer_menu_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Menu,
                        contentDescription = "Open Navigation Menu",
                        tint = TextPrimary
                    )
                }
            }
        },
        actions = {
            if (uiState.coreGovernance.emergencyStop.isEngaged) {
                Surface(
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .testTag("appbar_estop_badge"),
                    color = AccentRed.copy(alpha = 0.2f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AccentRed),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = "ESTOP",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = AccentRed,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { showModeDialog = true }
                    .testTag("internet_quick_toggle"),
                color = modeBadgeColor.copy(alpha = 0.15f),
                border = androidx.compose.foundation.BorderStroke(1.dp, modeBadgeColor)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = modeIcon,
                        contentDescription = "Network Policy Mode",
                        tint = modeBadgeColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = modeBadgeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = modeBadgeColor
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = SurfaceDark,
            titleContentColor = TextPrimary
        )
    )

    if (showModeDialog) {
        AlertDialog(
            onDismissRequest = { showModeDialog = false },
            containerColor = SurfaceDark,
            icon = {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = "Network Policy",
                    tint = CyanPrimary
                )
            },
            title = {
                Text(text = "Select Network Policy", color = TextPrimary, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "ATLAS Core AI always runs 100% locally. Choose how external web, MCP, and REST requests are authorized:",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    InternetMode.entries.forEach { mode ->
                        val selected = netMode == mode
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onSelectInternetMode(mode)
                                    showModeDialog = false
                                }
                                .testTag("quick_internet_mode_${mode.name}"),
                            color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = {
                                        onSelectInternetMode(mode)
                                        showModeDialog = false
                                    }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text(
                                        text = mode.label + if (mode == InternetMode.ASK) " (Default)" else "",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = if (selected) CyanPrimary else TextPrimary
                                    )
                                    Text(
                                        text = mode.summary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModeDialog = false }) {
                    Text(text = "Close", color = CyanPrimary)
                }
            }
        )
    }
}
