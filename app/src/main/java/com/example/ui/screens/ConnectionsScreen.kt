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
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import com.example.data.local.entities.ToolConnectionEntity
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

@Composable
fun ConnectionsScreen(
    uiState: MouseUiState,
    onSaveConnection: (name: String, type: String, target: String, authType: String, capabilitiesJson: String, requiresConfirmation: Boolean) -> Unit,
    onToggleConnection: (ToolConnectionEntity) -> Unit,
    onTestConnection: (ToolConnectionEntity) -> Unit,
    onDeleteConnection: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedFilter by remember { mutableStateOf("ALL") }
    var showAddDialog by remember { mutableStateOf(false) }

    val filters = listOf("ALL", "MCP", "API", "CUSTOM_TOOL")
    val filtered = uiState.connections.filter { conn ->
        when (selectedFilter) {
            "MCP" -> conn.connectionType.startsWith("MCP")
            "API" -> conn.connectionType.contains("API") || conn.connectionType == "LOCAL_HTTP"
            "CUSTOM_TOOL" -> conn.connectionType == "CUSTOM_TOOL" || conn.connectionType == "DATABASE_CONNECTOR"
            else -> true
        }
    }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .testTag("connections_screen")
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Hub, contentDescription = null, tint = VioletTertiary, modifier = Modifier.size(28.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Connections & Tool Registry",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary
                    )
                    Text(
                        text = "MCP clients/servers, REST APIs, local endpoints & custom tools",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Permission & Gate Status Banner
            val perm = uiState.permissionState
            val effectiveMode = if (perm.isInternetEnabled && perm.internetMode == com.example.security.InternetMode.ASK) {
                com.example.security.InternetMode.AUTOMATIC
            } else {
                perm.internetMode
            }
            val apiAllowed = effectiveMode != com.example.security.InternetMode.OFFLINE_ONLY && perm.allowOnlineAi
            val mcpAllowed = effectiveMode != com.example.security.InternetMode.OFFLINE_ONLY && perm.allowResearchAggregation
            val bannerColor = when (effectiveMode) {
                com.example.security.InternetMode.ASK -> CyanPrimary
                com.example.security.InternetMode.AUTOMATIC -> AccentGreen
                com.example.security.InternetMode.OFFLINE_ONLY -> AmberSecondary
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("connections_permission_banner"),
                shape = RoundedCornerShape(10.dp),
                color = SurfaceContainerDark,
                border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
            ) {
                Text(
                    text = when (effectiveMode) {
                        com.example.security.InternetMode.ASK ->
                            "Policy ASK (Settings → Network & Privacy) • Every HTTP MCP/REST call opens a single-use approval dialog • REST: ${if (apiAllowed) "ASK" else "OFF"} • MCP: ${if (mcpAllowed) "ASK" else "OFF"}"
                        com.example.security.InternetMode.AUTOMATIC ->
                            "Policy AUTOMATIC • Non-sensitive READ checks allowed (authenticated/write calls prompt) • REST: ${if (apiAllowed) "AUTO" else "OFF"} • MCP: ${if (mcpAllowed) "AUTO" else "OFF"}"
                        com.example.security.InternetMode.OFFLINE_ONLY ->
                            "Policy OFFLINE ONLY (Settings → Network & Privacy): All HTTP MCP/API probes are blocked."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = bannerColor,
                    modifier = Modifier.padding(12.dp)
                )
            }

            uiState.lastToolTestResult?.let { result ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("last_tool_test_result"),
                    shape = RoundedCornerShape(8.dp),
                    color = SurfaceVariantDark,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "Last Probe: $result",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = CyanPrimary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters) { filter ->
                    val selected = selectedFilter == filter
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { selectedFilter = filter },
                        color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                    ) {
                        Text(
                            text = filter,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (selected) CyanPrimary else TextSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (filtered.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No connections configured yet. Tap + to add an MCP server, REST API, or custom tool.",
                        color = TextMuted,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id }) { conn ->
                        ConnectionCard(
                            connection = conn,
                            onToggle = { onToggleConnection(conn) },
                            onTest = { onTestConnection(conn) },
                            onDelete = { onDeleteConnection(conn.id) }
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
                .testTag("add_connection_fab"),
            containerColor = CyanPrimary,
            contentColor = SurfaceDark
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add Connection")
        }
    }

    if (showAddDialog) {
        AddConnectionDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, type, target, auth, caps, confirm ->
                onSaveConnection(name, type, target, auth, caps, confirm)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun ConnectionCard(
    connection: ToolConnectionEntity,
    onToggle: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    val statusColor = when {
        connection.status == "CONNECTED" -> AccentGreen
        connection.status.startsWith("BLOCKED") || connection.status == "UNREACHABLE" -> AccentRed
        else -> CyanPrimary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("connection_card_${connection.name}"),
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
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Surface(
                        color = CyanPrimaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = connection.connectionType,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            color = CyanPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = connection.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = TextPrimary
                    )
                }
                Switch(
                    checked = connection.isEnabled,
                    onCheckedChange = { onToggle() }
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = connection.baseUrlOrTarget,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Status: ${connection.status} • Auth: ${connection.authType}" +
                    if (connection.requiresConfirmation) " • Owner Confirm Required" else "",
                style = MaterialTheme.typography.labelSmall,
                color = statusColor
            )
            if (connection.capabilitiesJson.isNotBlank() && connection.capabilitiesJson != "[]") {
                Text(
                    text = "Tools/Capabilities: ${connection.capabilitiesJson}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }
            connection.lastError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentRed,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onTest,
                    modifier = Modifier.testTag("test_connection_${connection.name}")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Test Endpoint")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete Connection", tint = TextMuted)
                }
            }
        }
    }
}

@Composable
private fun AddConnectionDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, type: String, target: String, auth: String, capsJson: String, confirm: Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var connectionType by remember { mutableStateOf("MCP_HTTP") }
    var target by remember { mutableStateOf("") }
    var authType by remember { mutableStateOf("NONE") }
    var toolsInput by remember { mutableStateOf("") }
    var requiresConfirmation by remember { mutableStateOf(true) }

    val types = listOf("MCP_HTTP", "MCP_STDIO", "REST_API", "LOCAL_HTTP", "CUSTOM_TOOL")
    val auths = listOf("NONE", "BEARER_KEYSTORE", "API_KEY_HEADER")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Connection / Tool", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(types) { type ->
                        val selected = connectionType == type
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { connectionType = type },
                            color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                        ) {
                            Text(type, fontSize = 11.sp, color = if (selected) CyanPrimary else TextSecondary, modifier = Modifier.padding(6.dp))
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Connection / Server Name") },
                    placeholder = { Text("e.g. Local Ollama / GitHub MCP") },
                    modifier = Modifier.fillMaxWidth().testTag("connection_name_input")
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = { Text("Endpoint URL or Local Command") },
                    placeholder = { Text("https://... or http://127.0.0.1:8080") },
                    modifier = Modifier.fillMaxWidth().testTag("connection_target_input")
                )
                OutlinedTextField(
                    value = toolsInput,
                    onValueChange = { toolsInput = it },
                    label = { Text("Tool Names (comma separated)") },
                    placeholder = { Text("search_docs, query_status") },
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(auths) { auth ->
                        val selected = authType == auth
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { authType = auth },
                            color = if (selected) CyanPrimaryContainer else SurfaceContainerDark,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle)
                        ) {
                            Text(auth, fontSize = 11.sp, color = if (selected) CyanPrimary else TextSecondary, modifier = Modifier.padding(6.dp))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = requiresConfirmation, onCheckedChange = { requiresConfirmation = it })
                    Text("Require owner confirmation before execution", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val toolsJson = toolsInput.split(",")
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
                    onConfirm(name, connectionType, target, authType, toolsJson, requiresConfirmation)
                },
                enabled = name.isNotBlank() && target.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = SurfaceDark),
                modifier = Modifier.testTag("save_connection_button")
            ) {
                Text("Save Connection", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
        },
        containerColor = SurfaceDark
    )
}
