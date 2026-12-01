package com.example.data.local.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "model_profiles",
    indices = [
        Index(value = ["providerType"], name = "idx_model_profiles_provider")
    ]
)
data class ModelProfileEntity(
    @PrimaryKey
    val id: String,
    val displayName: String,
    val providerType: String, // "LOCAL_GGUF", "GEMINI", "OPENAI_COMPATIBLE", "DESKTOP_HOST"
    @ColumnInfo(defaultValue = "")
    val family: String = "",
    @ColumnInfo(defaultValue = "")
    val architecture: String = "",
    @ColumnInfo(defaultValue = "")
    val parameterCount: String = "",
    @ColumnInfo(defaultValue = "")
    val quantization: String = "",
    @ColumnInfo(defaultValue = "1")
    val supportsText: Boolean = true,
    @ColumnInfo(defaultValue = "0")
    val supportsVision: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val supportsAudio: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val supportsTools: Boolean = false,
    @ColumnInfo(defaultValue = "2048")
    val contextWindow: Int = 2048,
    @ColumnInfo(defaultValue = "0")
    val minRamMb: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    val fileSizeBytes: Long = 0L,
    val localRelativePath: String? = null,
    val downloadUrl: String? = null,
    val expectedSha256: String? = null,
    val actualSha256: String? = null,
    val isChecksumVerified: Boolean? = null,
    @ColumnInfo(defaultValue = "NOT_DOWNLOADED")
    val runtimeStatus: String = "NOT_DOWNLOADED",
    val endpointUrl: String? = null,
    val modelIdentifier: String? = null,
    val credentialKeyId: String? = null, // Keystore reference ID only — never raw secrets
    val lastLoadTimeMs: Long? = null,
    val lastTokensPerSec: Double? = null,
    val lastPeakRamMb: Long? = null,
    @ColumnInfo(defaultValue = "0")
    val isPreferred: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "tool_connections",
    indices = [
        Index(value = ["connectionType"], name = "idx_tool_connections_type")
    ]
)
data class ToolConnectionEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val connectionType: String, // "MCP_HTTP", "MCP_STDIO", "REST_API", "LOCAL_HTTP", "DATABASE_CONNECTOR", "SMART_DEVICE", "CUSTOM_TOOL"
    val baseUrlOrTarget: String,
    @ColumnInfo(defaultValue = "NONE")
    val authType: String = "NONE", // "NONE", "BEARER_KEYSTORE", "API_KEY_HEADER", "OAUTH_KEYSTORE"
    val credentialKeyId: String? = null, // Keystore reference ID only — never raw secrets
    @ColumnInfo(defaultValue = "[]")
    val capabilitiesJson: String = "[]",
    @ColumnInfo(defaultValue = "[]")
    val allowedPermissionsJson: String = "[]",
    @ColumnInfo(defaultValue = "1")
    val isEnabled: Boolean = true,
    @ColumnInfo(defaultValue = "1")
    val requiresConfirmation: Boolean = true,
    @ColumnInfo(defaultValue = "DISCONNECTED")
    val status: String = "DISCONNECTED",
    val lastHealthCheckAt: Long? = null,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "tool_execution_logs",
    foreignKeys = [
        ForeignKey(
            entity = ToolConnectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["connectionId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["connectionId"], name = "idx_tool_logs_connection"),
        Index(value = ["executedAt"], name = "idx_tool_logs_executed")
    ]
)
data class ToolExecutionLogEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val connectionId: String? = null,
    val toolName: String,
    val operatingMode: String, // "SEARCH", "CONNECTION", "FULL_ACCESS"
    val requestSummary: String,
    val responseSummary: String? = null,
    val status: String, // "SUCCESS", "FAILED", "BLOCKED", "CANCELLED"
    @ColumnInfo(defaultValue = "0")
    val durationMs: Long = 0L,
    @ColumnInfo(defaultValue = "1")
    val requiresConfirmation: Boolean = true,
    @ColumnInfo(defaultValue = "0")
    val wasConfirmedByUser: Boolean = false,
    val executedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "device_registry")
data class DeviceRegistryEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val deviceName: String,
    val platform: String, // "ANDROID", "WINDOWS", "LINUX", "MACOS"
    val role: String, // "LOCAL_CLIENT", "INFERENCE_HOST", "FULL_ACCESS_TARGET"
    @ColumnInfo(defaultValue = "MANUAL")
    val transportType: String = "MANUAL", // "LOCAL_LAN", "SECURE_TUNNEL", "MANUAL"
    val endpointAddress: String? = null,
    @ColumnInfo(defaultValue = "PENDING")
    val trustStatus: String = "PENDING", // "TRUSTED", "PENDING", "REVOKED"
    @ColumnInfo(defaultValue = "[]")
    val capabilitiesJson: String = "[]",
    @ColumnInfo(defaultValue = "0")
    val syncMemoriesEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val syncConversationsEnabled: Boolean = false,
    val credentialKeyId: String? = null, // Keystore pairing secret reference only
    val lastSeenAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "attachments",
    indices = [
        Index(value = ["ownerType", "ownerId"], name = "idx_attachments_owner"),
        Index(value = ["sha256"], name = "idx_attachments_sha256")
    ]
)
data class AttachmentEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val ownerType: String, // "MESSAGE", "MEMORY", "KNOWLEDGE", "RESEARCH", "FULL_ACCESS_CAPTURE", "FILE_VAULT"
    val ownerId: String? = null,
    val fileName: String,
    val mimeType: String,
    val mediaCategory: String, // "IMAGE", "AUDIO", "VIDEO", "DOCUMENT", "SCREENSHOT", "OTHER"
    val localRelativePath: String,
    @ColumnInfo(defaultValue = "0")
    val sizeBytes: Long = 0L,
    val sha256: String,
    @ColumnInfo(defaultValue = "0")
    val isMissing: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "app_preferences")
data class AppPreferenceEntity(
    @PrimaryKey
    val prefKey: String,
    val prefValue: String,
    @ColumnInfo(defaultValue = "STRING")
    val valueType: String = "STRING", // "STRING", "BOOLEAN", "INT", "LONG", "JSON"
    @ColumnInfo(defaultValue = "CORE")
    val scope: String = "CORE", // "CORE", "SECURITY", "PROVIDER", "UI", "TRANSFER"
    @ColumnInfo(defaultValue = "1")
    val isExportable: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "backup_history")
data class BackupHistoryEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val operationType: String, // "JSON_EXPORT", "JSON_IMPORT", "SQLITE_SNAPSHOT_EXPORT", "SQLITE_SNAPSHOT_RESTORE"
    val archiveFormat: String, // "ATLAS_BACKUP_ARCHIVE", "MOUSE_BACKUP_ARCHIVE", "ATLAS_SQLITE_SNAPSHOT"
    val schemaVersion: Int,
    val resolutionMode: String? = null, // "MERGE", "REPLACE", "CANCELLED"
    val status: String, // "SUCCESS", "FAILED", "ROLLED_BACK", "CANCELLED"
    @ColumnInfo(defaultValue = "{}")
    val recordSummaryJson: String = "{}",
    val checksumSha256: String? = null,
    val errorMessage: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)
