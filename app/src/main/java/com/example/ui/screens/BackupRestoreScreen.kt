package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.service.BackupMetadata
import com.example.service.BackupRestoreService
import com.example.ui.MouseUiState
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentRed
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.CyanPrimaryContainer
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun BackupRestoreScreen(
    uiState: MouseUiState,
    onExportBackup: suspend () -> String,
    onInspectBackup: suspend (String) -> BackupMetadata? = { null },
    onRestoreBackup: suspend (json: String, clearExisting: Boolean) -> Boolean,
    onExportActiveConversation: suspend () -> String = { "" },
    onSuggestedConversationFilename: () -> String = { BackupRestoreService.suggestedConversationBackupFileName() },
    onCheckUriHasContent: suspend (Uri) -> Boolean = { false },
    onWriteJsonToUri: suspend (Uri, String) -> Boolean = { _, _ -> false },
    onReadJsonFromUri: suspend (Uri) -> String? = { null },
    onBackupSavedMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()

    var exportedJson by remember { mutableStateOf("") }
    var exportedConversationPreview by remember { mutableStateOf("") }
    var importJsonText by remember { mutableStateOf("") }
    var inspectedMeta by remember { mutableStateOf<BackupMetadata?>(null) }
    var inspectionAttempted by remember { mutableStateOf(false) }
    var clearExistingOnRestore by remember { mutableStateOf(false) }
    var showRestoreConfirmDialog by remember { mutableStateOf(false) }

    var pendingSafPayload by remember { mutableStateOf<String?>(null) }
    var pendingSafLabel by remember { mutableStateOf("Backup") }
    var pendingOverwriteTarget by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var lastSavedBanner by remember { mutableStateOf<String?>(null) }

    val saveJsonDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val payload = pendingSafPayload
        if (uri == null || payload.isNullOrBlank()) {
            pendingSafPayload = null
            return@rememberLauncherForActivityResult
        }
        coroutineScope.launch {
            val hasExisting = onCheckUriHasContent(uri)
            if (hasExisting) {
                pendingOverwriteTarget = uri to payload
            } else {
                val ok = onWriteJsonToUri(uri, payload)
                pendingSafPayload = null
                if (ok) {
                    val bytes = payload.toByteArray(Charsets.UTF_8).size
                    val msg = "$pendingSafLabel saved to JSON file ($bytes bytes, UTF-8)."
                    lastSavedBanner = msg
                    onBackupSavedMessage(msg)
                }
            }
        }
    }

    val openJsonDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val loaded = onReadJsonFromUri(uri)
            if (!loaded.isNullOrBlank()) {
                importJsonText = loaded
                inspectedMeta = onInspectBackup(loaded)
                inspectionAttempted = true
            }
        }
    }

    val activeConversation = uiState.conversations.firstOrNull { it.id == uiState.activeConversationId }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // Header
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Backup, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(28.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "Backup & Restore Vault",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary
                )
                Text(
                    text = "Structured UTF-8 .json export via Android file picker • Zero secrets exported",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Primary Active Conversation JSON Backup Card (SAF File Picker)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.4f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "ACTIVE CONVERSATION JSON BACKUP (SCHEMA v1)",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                    color = CyanPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Conversation: ${activeConversation?.title ?: "Active Session"} • ${uiState.messages.size} message(s)",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Saves the complete active conversation with chronological ISO-8601 timestamps, roles, and full UTF-8 text as a portable .json file (${onSuggestedConversationFilename()}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        coroutineScope.launch {
                            val json = onExportActiveConversation()
                            if (json.isNotBlank()) {
                                exportedConversationPreview = json
                                pendingSafPayload = json
                                pendingSafLabel = "Conversation backup"
                                saveJsonDocumentLauncher.launch(onSuggestedConversationFilename())
                            }
                        }
                    },
                    enabled = uiState.activeConversationId.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("backup_conversation_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = SurfaceDark)
                ) {
                    Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.backup_conversation_button), fontWeight = FontWeight.Bold)
                }

                lastSavedBanner?.let { banner ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = AccentGreen,
                        modifier = Modifier.testTag("backup_saved_status_banner")
                    )
                }

                if (exportedConversationPreview.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = exportedConversationPreview.take(500) +
                            if (exportedConversationPreview.length > 500) "\n..." else "",
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        maxLines = 5
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Full Vault Export Section
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderSubtle)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "CREATE FULL VAULT ARCHIVE (ATLAS v2)",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                    color = TextMuted
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Exports ${uiState.conversations.size} conversation(s), ${uiState.messages.size} active message(s), ${uiState.memories.size} memories, ${uiState.knowledgeList.size} knowledge card(s), ${uiState.researchList.size} research record(s), ${uiState.connections.size} connection config(s), ${uiState.registeredDevices.size} device(s), ${uiState.attachments.size} attachment metadata entry(ies), and non-secret preferences.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            exportedJson = onExportBackup()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("export_backup_button")
                ) {
                    Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generate Full Vault Archive JSON", fontWeight = FontWeight.Bold)
                }

                if (exportedJson.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Archive Ready (${exportedJson.length} chars)",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = {
                            val dateStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
                            pendingSafPayload = exportedJson
                            pendingSafLabel = "Full vault archive"
                            saveJsonDocumentLauncher.launch("ATLAS_Vault_Archive_${dateStr}.json")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("save_archive_saf_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPrimaryContainer,
                            contentColor = CyanPrimary
                        )
                    ) {
                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.backup_save_archive_button), fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = exportedJson.take(600) + if (exportedJson.length > 600) "...\n[Full payload ready for file export]" else "",
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        maxLines = 6
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Restore Section
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderSubtle)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "INSPECT & RESTORE BACKUP (.JSON)",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                    color = TextMuted
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        openJsonDocumentLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_backup_file_button")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.backup_open_file_button))
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = importJsonText,
                    onValueChange = {
                        importJsonText = it
                        inspectedMeta = null
                        inspectionAttempted = false
                    },
                    placeholder = {
                        Text(
                            "Or paste ATLAS Conversation Backup v1 / Vault Archive v2 JSON here...",
                            fontSize = 12.sp,
                            color = TextMuted
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("restore_json_input"),
                    shape = RoundedCornerShape(10.dp),
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                )

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            inspectedMeta = onInspectBackup(importJsonText)
                            inspectionAttempted = true
                        }
                    },
                    enabled = importJsonText.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("inspect_backup_button")
                ) {
                    Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Inspect & Verify Backup Schema")
                }

                if (inspectionAttempted) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val meta = inspectedMeta
                    if (meta == null) {
                        Text(
                            text = "Unrecognized or invalid backup JSON format.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentRed
                        )
                    } else {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("backup_inspection_summary"),
                            shape = RoundedCornerShape(8.dp),
                            color = SurfaceDark,
                            border = BorderStroke(1.dp, if (meta.checksumValid) AccentGreen else AccentRed)
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "${meta.format} v${meta.version} • Integrity: ${if (meta.checksumValid) "VALID" else "MISMATCH"}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (meta.checksumValid) AccentGreen else AccentRed
                                )
                                Text(
                                    text = "Conv: ${meta.conversationCount} • Msg: ${meta.messageCount} • Mem: ${meta.memoryCount} • Knowledge: ${meta.knowledgeCount} • Research: ${meta.researchCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                                if (meta.format != BackupRestoreService.FORMAT_CONVERSATION_BACKUP && meta.version >= 2) {
                                    Text(
                                        text = "Conn: ${meta.connectionCount} • Devices: ${meta.deviceCount} • Files: ${meta.attachmentCount} • Prefs: ${meta.preferenceCount}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = clearExistingOnRestore,
                        onCheckedChange = { clearExistingOnRestore = it }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Wipe and replace existing records (otherwise merges transactionally)",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Button(
                    onClick = { showRestoreConfirmDialog = true },
                    enabled = importJsonText.isNotBlank() && (inspectedMeta?.checksumValid != false),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("trigger_restore_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimaryContainer,
                        contentColor = CyanPrimary
                    )
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Validate & Restore Backup", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (uiState.backupHistory.isNotEmpty()) {
            Spacer(modifier = Modifier.height(20.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = SurfaceVariantDark,
                border = BorderStroke(1.dp, BorderSubtle)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "RECENT BACKUP OPERATIONS (${uiState.backupHistory.size})",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = TextMuted
                    )
                    HorizontalDivider(color = BorderSubtle)
                    uiState.backupHistory.take(5).forEach { entry ->
                        Text(
                            text = "${entry.operationType} • ${entry.archiveFormat} v${entry.schemaVersion} • ${entry.status}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                            color = if (entry.status == "SUCCESS") AccentGreen else AmberSecondary
                        )
                    }
                }
            }
        }
    }

    pendingOverwriteTarget?.let { (uri, payload) ->
        AlertDialog(
            onDismissRequest = {
                pendingOverwriteTarget = null
                pendingSafPayload = null
            },
            title = { Text("Overwrite Existing File?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "The selected destination file already contains data. Do you want to overwrite it with this ATLAS JSON backup?",
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        coroutineScope.launch {
                            val ok = onWriteJsonToUri(uri, payload)
                            pendingOverwriteTarget = null
                            pendingSafPayload = null
                            if (ok) {
                                val bytes = payload.toByteArray(Charsets.UTF_8).size
                                val msg = "$pendingSafLabel overwritten ($bytes bytes, UTF-8)."
                                lastSavedBanner = msg
                                onBackupSavedMessage(msg)
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_overwrite_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = AmberSecondary, contentColor = SurfaceDark)
                ) {
                    Text("Overwrite", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingOverwriteTarget = null
                        pendingSafPayload = null
                    }
                ) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = SurfaceDark
        )
    }

    if (showRestoreConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmDialog = false },
            title = { Text("Confirm Backup Restoration", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = if (clearExistingOnRestore) {
                        "Warning: You have selected 'Wipe and replace'. All current local conversations, memories, knowledge cards, connections, and devices will be replaced inside a rollback-safe transaction."
                    } else {
                        "Matching conversation/records from this backup will be restored cleanly inside a rollback-safe Room transaction."
                    },
                    color = if (clearExistingOnRestore) AccentRed else TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        coroutineScope.launch {
                            onRestoreBackup(importJsonText, clearExistingOnRestore)
                            showRestoreConfirmDialog = false
                            importJsonText = ""
                            inspectedMeta = null
                            inspectionAttempted = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (clearExistingOnRestore) AccentRed else CyanPrimary,
                        contentColor = SurfaceDark
                    )
                ) {
                    Text("Execute Restore", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirmDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = SurfaceDark
        )
    }
}
