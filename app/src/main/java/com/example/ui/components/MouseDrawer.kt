package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.MouseScreen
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

data class DrawerItem(
    val screen: MouseScreen,
    val title: String,
    val icon: ImageVector,
    val testTag: String
)

@Composable
fun MouseDrawer(
    uiState: MouseUiState,
    onNavigate: (MouseScreen) -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onCloseDrawer: () -> Unit,
    onBackupActiveConversation: (() -> Unit)? = null
) {
    ModalDrawerSheet(
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth(0.86f)
            .widthIn(max = 320.dp),
        drawerContainerColor = SurfaceDark,
        drawerContentColor = TextPrimary,
        windowInsets = WindowInsets.ime.union(DrawerDefaults.windowInsets)
    ) {
        AtlasNavigationContent(
            uiState = uiState,
            onNavigate = { screen ->
                onNavigate(screen)
                onCloseDrawer()
            },
            onNewConversation = {
                onNewConversation()
                onCloseDrawer()
            },
            onSelectConversation = { id ->
                onSelectConversation(id)
                onCloseDrawer()
            },
            onDeleteConversation = onDeleteConversation,
            onBackupActiveConversation = onBackupActiveConversation?.let { backup ->
                {
                    backup()
                    onCloseDrawer()
                }
            }
        )
    }
}

@Composable
fun AtlasPermanentSidebar(
    uiState: MouseUiState,
    onNavigate: (MouseScreen) -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onBackupActiveConversation: (() -> Unit)? = null
) {
    PermanentDrawerSheet(
        modifier = Modifier.width(300.dp),
        drawerContainerColor = SurfaceDark,
        drawerContentColor = TextPrimary
    ) {
        AtlasNavigationContent(
            uiState = uiState,
            onNavigate = onNavigate,
            onNewConversation = onNewConversation,
            onSelectConversation = onSelectConversation,
            onDeleteConversation = onDeleteConversation,
            onBackupActiveConversation = onBackupActiveConversation
        )
    }
}

@Composable
fun AtlasNavigationContent(
    uiState: MouseUiState,
    onNavigate: (MouseScreen) -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onBackupActiveConversation: (() -> Unit)? = null
) {
    var workspaceExpanded by rememberSaveable { mutableStateOf(true) }
    var systemExpanded by rememberSaveable { mutableStateOf(false) }

    val workspaceItems = listOf(
        DrawerItem(MouseScreen.MEMORY, "Personal Memory", Icons.Default.Psychology, "nav_memory"),
        DrawerItem(MouseScreen.KNOWLEDGE, "Knowledge Base", Icons.AutoMirrored.Filled.MenuBook, "nav_knowledge"),
        DrawerItem(MouseScreen.RESEARCH, "Independent Research", Icons.Default.TravelExplore, "nav_research"),
        DrawerItem(MouseScreen.CONNECTIONS, "Connections", Icons.Default.Hub, "nav_connections"),
        DrawerItem(MouseScreen.DEVICE_CONTROL, "Device Control", Icons.Default.Devices, "nav_device_control"),
        DrawerItem(MouseScreen.FILES_ATTACHMENTS, "Files & Attachments", Icons.Default.FolderOpen, "nav_files_attachments")
    )

    val systemItems = listOf(
        DrawerItem(MouseScreen.CORE_GOVERNANCE, "Hard & Soft Core", Icons.Default.AdminPanelSettings, "nav_core_governance"),
        DrawerItem(MouseScreen.AUTONOMY, "Device Actions & Autonomy", Icons.Default.Security, "nav_autonomy"),
        DrawerItem(MouseScreen.ACTIVITY_LOGS, "Activity & Execution Logs", Icons.Default.History, "nav_activity_logs"),
        DrawerItem(MouseScreen.BACKUP_RESTORE, "Backup & Restore", Icons.Default.Backup, "nav_backup"),
        DrawerItem(MouseScreen.SETTINGS, "Settings", Icons.Default.Settings, "nav_settings"),
        DrawerItem(MouseScreen.ABOUT, "About ATLAS", Icons.Default.Info, "nav_about")
    )

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(14.dp)
            .testTag("drawer_scroll_container")
    ) {
        // HEADER — Clickable ATLAS Logo opening Personal Knowledge Profile
        val isProfileSelected = uiState.currentScreen == MouseScreen.PERSONAL_PROFILE
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onNavigate(MouseScreen.PERSONAL_PROFILE) }
                .testTag("drawer_atlas_logo_profile"),
            color = if (isProfileSelected) SurfaceVariantDark else SurfaceContainerDark,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (isProfileSelected) CyanPrimary else BorderSubtle
            ),
            shape = RoundedCornerShape(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CyanPrimaryContainer)
                        .border(1.5.dp, CyanPrimary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "A",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        ),
                        color = CyanPrimary
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ATLAS",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.5.sp
                        ),
                        color = CyanPrimary
                    )
                    Text(
                        text = "Personal Knowledge Profile",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${uiState.interactionMode.label} • ${uiState.operatingMode.name}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = VioletTertiary
                    )
                }
                Icon(
                    imageVector = Icons.Default.AccountCircle,
                    contentDescription = "Open Personal Knowledge Profile",
                    tint = if (isProfileSelected) CyanPrimary else TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // MAIN
        SectionHeaderLabel("MAIN")
        Spacer(modifier = Modifier.height(6.dp))

        Button(
            onClick = onNewConversation,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("new_conversation_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = CyanPrimaryContainer,
                contentColor = CyanPrimary
            ),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "New Conversation", modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = "New Conversation", fontWeight = FontWeight.SemiBold)
        }

        Spacer(modifier = Modifier.height(4.dp))

        DrawerNavItemRow(
            item = DrawerItem(MouseScreen.CHAT, "Chat / Terminal", Icons.AutoMirrored.Filled.Chat, "nav_chat"),
            selected = uiState.currentScreen == MouseScreen.CHAT,
            onClick = { onNavigate(MouseScreen.CHAT) }
        )

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = BorderSubtle)
        Spacer(modifier = Modifier.height(6.dp))

        // KNOWLEDGE & WORKSPACE (Expandable)
        ExpandableGroupHeader(
            title = "KNOWLEDGE & WORKSPACE",
            expanded = workspaceExpanded,
            onToggle = { workspaceExpanded = !workspaceExpanded },
            testTag = "section_knowledge_workspace"
        )
        AnimatedVisibility(visible = workspaceExpanded) {
            Column {
                workspaceItems.forEach { item ->
                    DrawerNavItemRow(
                        item = item,
                        selected = uiState.currentScreen == item.screen,
                        onClick = { onNavigate(item.screen) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = BorderSubtle)
        Spacer(modifier = Modifier.height(6.dp))

        // SYSTEM (Expandable)
        ExpandableGroupHeader(
            title = "SYSTEM",
            expanded = systemExpanded,
            onToggle = { systemExpanded = !systemExpanded },
            testTag = "section_system"
        )
        AnimatedVisibility(visible = systemExpanded) {
            Column {
                systemItems.forEach { item ->
                    DrawerNavItemRow(
                        item = item,
                        selected = uiState.currentScreen == item.screen,
                        onClick = { onNavigate(item.screen) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = BorderSubtle)
        Spacer(modifier = Modifier.height(8.dp))

        // RECENT CONVERSATIONS
        SectionHeaderLabel("CONVERSATIONS (${uiState.conversations.size})")
        Spacer(modifier = Modifier.height(4.dp))

        uiState.conversations.take(6).forEach { conv ->
            val isActive = conv.id == uiState.activeConversationId
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelectConversation(conv.id) },
                color = if (isActive) SurfaceVariantDark else SurfaceContainerDark
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = conv.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isActive) CyanPrimary else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (uiState.conversations.size > 1) {
                        IconButton(
                            onClick = { onDeleteConversation(conv.id) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete Conversation",
                                tint = TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        if (onBackupActiveConversation != null && uiState.activeConversationId.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            androidx.compose.material3.OutlinedButton(
                onClick = onBackupActiveConversation,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("drawer_backup_conversation_button"),
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
            ) {
                Icon(
                    imageVector = Icons.Default.Backup,
                    contentDescription = "Backup Conversation",
                    tint = CyanPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Backup Conversation (.json)",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanPrimary
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f, fill = false))
        Spacer(modifier = Modifier.height(14.dp))

        // FOOTER
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(SurfaceContainerDark)
                .padding(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Security: Strictly Enforced",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
                Text(
                    text = if (uiState.permissionState.isInternetEnabled) "Net: ON" else "Net: OFF",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (uiState.permissionState.isInternetEnabled) AccentGreen else AmberSecondary
                )
            }
        }
    }
}

@Composable
private fun SectionHeaderLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            letterSpacing = 1.sp,
            fontWeight = FontWeight.Bold
        ),
        color = TextMuted,
        modifier = Modifier.padding(horizontal = 6.dp)
    )
}

@Composable
private fun ExpandableGroupHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onToggle() }
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(
                letterSpacing = 1.sp,
                fontWeight = FontWeight.Bold
            ),
            color = TextSecondary
        )
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = if (expanded) "Collapse $title" else "Expand $title",
            tint = TextMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun DrawerNavItemRow(
    item: DrawerItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    NavigationDrawerItem(
        label = { Text(text = item.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        selected = selected,
        onClick = onClick,
        icon = {
            Icon(
                imageVector = item.icon,
                contentDescription = item.title,
                tint = if (selected) CyanPrimary else TextSecondary
            )
        },
        modifier = Modifier
            .padding(vertical = 1.dp)
            .testTag(item.testTag),
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = SurfaceVariantDark,
            selectedTextColor = CyanPrimary,
            unselectedTextColor = TextPrimary
        ),
        shape = RoundedCornerShape(10.dp)
    )
}
