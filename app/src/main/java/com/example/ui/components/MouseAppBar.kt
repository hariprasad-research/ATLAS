package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.security.InternetMode
import com.example.ui.MouseScreen
import com.example.ui.MouseUiState
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentRed
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.CyanPrimaryContainer
import com.example.ui.theme.SurfaceContainerDark
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MouseAppBar(
    uiState: MouseUiState,
    showMenuButton: Boolean = true,
    onMenuClick: () -> Unit,
    onLogoClick: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onToggleInternet: (Boolean) -> Unit,
    onSelectInternetMode: (InternetMode) -> Unit = { mode ->
        onToggleInternet(mode == InternetMode.AUTOMATIC)
    },
    modifier: Modifier = Modifier
) {
    var showModeDialog by remember { mutableStateOf(false) }

    val (runtimeLabel, runtimeDotColor) = when (uiState.builtInModel.status) {
        ModelRuntimeStatus.LOADED_ACTIVE -> "Neural" to AccentGreen
        ModelRuntimeStatus.ACTIVELY_GENERATING -> "Active" to CyanPrimary
        ModelRuntimeStatus.LOADING, ModelRuntimeStatus.PROVISIONING -> "Loading" to AmberSecondary
        ModelRuntimeStatus.VERIFYING -> "Verifying" to CyanPrimary
        ModelRuntimeStatus.ERROR -> "Error" to AccentRed
        ModelRuntimeStatus.READY_STANDBY -> "Ready" to CyanPrimary
        ModelRuntimeStatus.UNAVAILABLE_DEGRADED -> "Local" to AmberSecondary
    }

    val secondaryScreenTitle = when (uiState.currentScreen) {
        MouseScreen.CHAT -> null
        MouseScreen.PERSONAL_PROFILE -> "Profile"
        MouseScreen.MEMORY -> "Memory Vault"
        MouseScreen.KNOWLEDGE -> "Knowledge Base"
        MouseScreen.RESEARCH -> "Research Lab"
        MouseScreen.CONNECTIONS -> "Connections"
        MouseScreen.DEVICE_CONTROL -> "Device Control"
        MouseScreen.FILES_ATTACHMENTS -> "Files & Attachments"
        MouseScreen.AUTONOMY -> "Autonomy"
        MouseScreen.CORE_GOVERNANCE -> "Core Governance"
        MouseScreen.ACTIVITY_LOGS -> "Activity Logs"
        MouseScreen.BACKUP_RESTORE -> "Backup & Restore"
        MouseScreen.SETTINGS -> "Settings"
        MouseScreen.ABOUT -> "About ATLAS"
    }

    val netMode = uiState.permissionState.internetMode
    val (modeBadgeLabel, modeBadgeColor, modeIcon) = when (netMode) {
        InternetMode.ASK -> Triple("ASK", CyanPrimary, Icons.Default.Shield)
        InternetMode.AUTOMATIC -> Triple("AUTO", AccentGreen, Icons.Default.Public)
        InternetMode.OFFLINE_ONLY -> Triple("OFF", AmberSecondary, Icons.Default.PublicOff)
    }

    Column(modifier = modifier.fillMaxWidth().background(BackgroundDark)) {
        TopAppBar(
            modifier = Modifier.testTag("mouse_app_bar"),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onLogoClick() }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("appbar_atlas_logo_profile"),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "ATLAS",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 1.8.sp
                            ),
                            color = TextPrimary,
                            maxLines = 1
                        )
                        if (secondaryScreenTitle != null) {
                            Text(
                                text = secondaryScreenTitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier.testTag("header_runtime_status_pill"),
                        color = SurfaceContainerDark,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, BorderSubtle)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(runtimeDotColor)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = runtimeLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = TextSecondary,
                                maxLines = 1
                            )
                        }
                    }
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
                            contentDescription = stringResource(R.string.header_open_menu_desc),
                            tint = TextSecondary
                        )
                    }
                }
            },
            actions = {
                if (uiState.coreGovernance.emergencyStop.isEngaged) {
                    Surface(
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .testTag("appbar_estop_badge"),
                        color = AccentRed.copy(alpha = 0.16f),
                        border = BorderStroke(0.75.dp, AccentRed),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "ESTOP",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            ),
                            color = AccentRed,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { showModeDialog = true }
                        .padding(horizontal = 4.dp)
                        .semantics(mergeDescendants = true) {}
                        .testTag("internet_quick_toggle"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = modeBadgeColor.copy(alpha = 0.10f),
                        border = BorderStroke(0.75.dp, modeBadgeColor.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = modeIcon,
                                contentDescription = "Network Policy Mode",
                                tint = modeBadgeColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = modeBadgeLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 10.sp
                                ),
                                color = modeBadgeColor
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onSettingsClick,
                    modifier = Modifier.testTag("header_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = stringResource(R.string.header_open_settings_desc),
                        tint = if (uiState.currentScreen == MouseScreen.SETTINGS) CyanPrimary else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = BackgroundDark,
                titleContentColor = TextPrimary
            )
        )
        HorizontalDivider(thickness = 0.5.dp, color = BorderSubtle)
    }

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
                            border = BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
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
