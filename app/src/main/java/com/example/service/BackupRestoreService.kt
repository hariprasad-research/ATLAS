package com.example.service

import androidx.room.withTransaction
import com.example.data.local.AppDatabase
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.AttachmentEntity
import com.example.data.local.entities.BackupHistoryEntity
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.DeviceRegistryEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ModelProfileEntity
import com.example.data.local.entities.ResearchEntity
import com.example.data.local.entities.SecurityAuditEntity
import com.example.data.local.entities.ToolConnectionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

data class BackupMetadata(
    val format: String = "ATLAS_BACKUP_ARCHIVE",
    val version: Int,
    val exportTimestamp: Long,
    val conversationCount: Int,
    val messageCount: Int,
    val memoryCount: Int,
    val knowledgeCount: Int,
    val researchCount: Int,
    val connectionCount: Int = 0,
    val deviceCount: Int = 0,
    val attachmentCount: Int = 0,
    val preferenceCount: Int = 0,
    val modelProfileCount: Int = 0,
    val checksumValid: Boolean = true
)

class BackupRestoreService(private val database: AppDatabase) {

    suspend fun createBackupJson(): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val root = JSONObject()
        root.put("format", FORMAT_ATLAS_ARCHIVE)
        root.put("version", CURRENT_ARCHIVE_VERSION)
        root.put("dbSchemaVersion", CURRENT_DB_SCHEMA_VERSION)
        root.put("exportedAt", now)
        root.put("sourceAppVersion", "1.0")
        root.put("sourcePlatform", "ANDROID")

        val data = JSONObject()

        // 1. Conversations
        val conversations = database.conversationDao().getAllConversationsList()
        val convArray = JSONArray()
        for (c in conversations) {
            convArray.put(JSONObject().apply {
                put("id", c.id)
                put("title", c.title)
                put("createdAt", c.createdAt)
                put("updatedAt", c.updatedAt)
                put("activeMode", c.activeMode)
                put("isArchived", c.isArchived)
            })
        }
        data.put("conversations", convArray)

        // 2. Messages (full v2 columns)
        val messages = database.messageDao().getAllMessages()
        val messageArray = JSONArray()
        for (m in messages) {
            messageArray.put(JSONObject().apply {
                put("id", m.id)
                put("conversationId", m.conversationId)
                put("role", m.role)
                put("content", m.content)
                put("providerUsed", m.providerUsed)
                put("isOnline", m.isOnline)
                put("timestamp", m.timestamp)
                put("sourcesJson", m.sourcesJson)
                put("confidence", m.confidence.toDouble())
                put("operatingMode", m.operatingMode)
                put("attachmentIdsJson", m.attachmentIdsJson)
            })
        }
        data.put("messages", messageArray)

        // 3. Memories (full v2 columns; FTS table is auto-synced by Room triggers)
        val memories = database.memoryDao().getAllMemoriesList()
        val memArray = JSONArray()
        for (mem in memories) {
            memArray.put(JSONObject().apply {
                put("id", mem.id)
                put("category", mem.category)
                put("key", mem.key)
                put("content", mem.content)
                put("importance", mem.importance)
                put("createdAt", mem.createdAt)
                put("updatedAt", mem.updatedAt)
                put("sourceMode", mem.sourceMode)
                put("accessCount", mem.accessCount)
                if (mem.lastAccessedAt != null) put("lastAccessedAt", mem.lastAccessedAt)
            })
        }
        data.put("memories", memArray)

        // 4. Knowledge Base (full v2 columns)
        val knowledge = database.knowledgeDao().getAllKnowledgeList()
        val knArray = JSONArray()
        for (k in knowledge) {
            knArray.put(JSONObject().apply {
                put("id", k.id)
                put("title", k.title)
                put("category", k.category)
                put("content", k.content)
                put("tags", k.tags)
                put("isVerified", k.isVerified)
                put("createdAt", k.createdAt)
                put("updatedAt", k.updatedAt)
                if (k.sourceUri != null) put("sourceUri", k.sourceUri)
            })
        }
        data.put("knowledge", knArray)

        // 5. Research Records (full v2 columns)
        val research = database.researchDao().getAllResearchList()
        val resArray = JSONArray()
        for (r in research) {
            resArray.put(JSONObject().apply {
                put("id", r.id)
                put("question", r.question)
                put("answer", r.answer)
                put("sourcesJson", r.sourcesJson)
                put("publisher", r.publisher)
                put("researchTimestamp", r.researchTimestamp)
                if (r.verificationTimestamp != null) put("verificationTimestamp", r.verificationTimestamp)
                put("confidence", r.confidence.toDouble())
                put("verificationStatus", r.verificationStatus)
                put("originMode", r.originMode)
            })
        }
        data.put("research", resArray)

        // 6. Model Profiles (non-secret metadata only; omits credentialKeyId)
        val modelProfiles = database.modelProfileDao().getAllModelsList()
        val modelArray = JSONArray()
        for (mp in modelProfiles) {
            modelArray.put(JSONObject().apply {
                put("id", mp.id)
                put("displayName", mp.displayName)
                put("providerType", mp.providerType)
                put("family", mp.family)
                put("architecture", mp.architecture)
                put("parameterCount", mp.parameterCount)
                put("quantization", mp.quantization)
                put("supportsText", mp.supportsText)
                put("supportsVision", mp.supportsVision)
                put("supportsAudio", mp.supportsAudio)
                put("supportsTools", mp.supportsTools)
                put("contextWindow", mp.contextWindow)
                put("minRamMb", mp.minRamMb)
                put("fileSizeBytes", mp.fileSizeBytes)
                if (mp.localRelativePath != null) put("localRelativePath", mp.localRelativePath)
                if (mp.downloadUrl != null) put("downloadUrl", mp.downloadUrl)
                if (mp.expectedSha256 != null) put("expectedSha256", mp.expectedSha256)
                if (mp.actualSha256 != null) put("actualSha256", mp.actualSha256)
                if (mp.isChecksumVerified != null) put("isChecksumVerified", mp.isChecksumVerified)
                put("runtimeStatus", mp.runtimeStatus)
                if (mp.endpointUrl != null) put("endpointUrl", mp.endpointUrl)
                if (mp.modelIdentifier != null) put("modelIdentifier", mp.modelIdentifier)
                put("isPreferred", mp.isPreferred)
                put("updatedAt", mp.updatedAt)
            })
        }
        data.put("modelProfiles", modelArray)

        // 7. Tool Connections (non-secret configs only; omits credentialKeyId)
        val connections = database.toolConnectionDao().getAllConnectionsList()
        val connArray = JSONArray()
        for (tc in connections) {
            connArray.put(JSONObject().apply {
                put("id", tc.id)
                put("name", tc.name)
                put("connectionType", tc.connectionType)
                put("baseUrlOrTarget", tc.baseUrlOrTarget)
                put("authType", tc.authType)
                put("capabilitiesJson", tc.capabilitiesJson)
                put("allowedPermissionsJson", tc.allowedPermissionsJson)
                put("isEnabled", tc.isEnabled)
                put("requiresConfirmation", tc.requiresConfirmation)
                put("status", tc.status)
                if (tc.lastHealthCheckAt != null) put("lastHealthCheckAt", tc.lastHealthCheckAt)
                if (tc.lastError != null) put("lastError", tc.lastError)
                put("createdAt", tc.createdAt)
                put("updatedAt", tc.updatedAt)
            })
        }
        data.put("toolConnections", connArray)

        // 8. Device Registry (non-secret metadata only; omits credentialKeyId)
        val devices = database.deviceRegistryDao().getAllDevicesList()
        val devArray = JSONArray()
        for (d in devices) {
            devArray.put(JSONObject().apply {
                put("id", d.id)
                put("deviceName", d.deviceName)
                put("platform", d.platform)
                put("role", d.role)
                put("transportType", d.transportType)
                if (d.endpointAddress != null) put("endpointAddress", d.endpointAddress)
                put("trustStatus", d.trustStatus)
                put("capabilitiesJson", d.capabilitiesJson)
                put("syncMemoriesEnabled", d.syncMemoriesEnabled)
                put("syncConversationsEnabled", d.syncConversationsEnabled)
                if (d.lastSeenAt != null) put("lastSeenAt", d.lastSeenAt)
                put("createdAt", d.createdAt)
                put("updatedAt", d.updatedAt)
            })
        }
        data.put("deviceRegistry", devArray)

        // 9. Attachments (metadata & SHA-256 only; never binary file blobs or GGUF weights)
        val attachments = database.attachmentDao().getAllAttachmentsList()
        val attArray = JSONArray()
        for (att in attachments) {
            attArray.put(JSONObject().apply {
                put("id", att.id)
                put("ownerType", att.ownerType)
                if (att.ownerId != null) put("ownerId", att.ownerId)
                put("fileName", att.fileName)
                put("mimeType", att.mimeType)
                put("mediaCategory", att.mediaCategory)
                put("localRelativePath", att.localRelativePath)
                put("sizeBytes", att.sizeBytes)
                put("sha256", att.sha256)
                put("isMissing", att.isMissing)
                put("createdAt", att.createdAt)
            })
        }
        data.put("attachments", attArray)

        // 10. App Preferences (exportable & non-secret only)
        val preferences = database.appPreferenceDao().getExportablePreferences()
            .filter { isSafeExportablePrefKey(it.prefKey) }
        val prefArray = JSONArray()
        for (p in preferences) {
            prefArray.put(JSONObject().apply {
                put("prefKey", p.prefKey)
                put("prefValue", p.prefValue)
                put("valueType", p.valueType)
                put("scope", p.scope)
                put("isExportable", p.isExportable)
                put("updatedAt", p.updatedAt)
            })
        }
        data.put("preferences", prefArray)

        // Zero-secret assertion guard before manifest signing
        assertNoSecretLeakage(data)

        val canonicalSourceData = JSONObject(data.toString())
        val payloadSha256 = sha256Hex(canonicalJson(canonicalSourceData))
        val counts = JSONObject().apply {
            put("conversations", conversations.size)
            put("messages", messages.size)
            put("memories", memories.size)
            put("knowledge", knowledge.size)
            put("research", research.size)
            put("modelProfiles", modelProfiles.size)
            put("toolConnections", connections.size)
            put("deviceRegistry", devices.size)
            put("attachments", attachments.size)
            put("preferences", preferences.size)
        }
        val manifest = JSONObject().apply {
            put("counts", counts)
            put("payloadSha256", payloadSha256)
            put("containsSecrets", false)
        }

        root.put("manifest", manifest)
        root.put("data", data)

        database.backupHistoryDao().insertHistory(
            BackupHistoryEntity(
                operationType = "JSON_EXPORT",
                archiveFormat = FORMAT_ATLAS_ARCHIVE,
                schemaVersion = CURRENT_ARCHIVE_VERSION,
                status = "SUCCESS",
                recordSummaryJson = counts.toString(),
                checksumSha256 = payloadSha256,
                timestamp = now
            )
        )

        root.toString(2)
    }

    suspend fun createConversationBackupJson(conversationId: String): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val conversation = database.conversationDao().getConversationById(conversationId)
            ?: throw IllegalArgumentException("Conversation '$conversationId' was not found.")
        val messages = database.messageDao().getMessagesList(conversationId)

        val messagesArray = JSONArray()
        for (m in messages) {
            messagesArray.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("role", m.role)
                    put("content", m.content)
                    put("timestamp", formatIsoTimestamp(m.timestamp))
                    put("operating_mode", m.operatingMode)
                    put("provider_used", m.providerUsed)
                    put("is_online", m.isOnline)
                    put("confidence", m.confidence.toDouble())
                    val sourcesArray = runCatching { JSONArray(m.sourcesJson) }.getOrNull() ?: JSONArray()
                    put("sources", sourcesArray)
                }
            )
        }

        val conversationJson = JSONObject().apply {
            put("id", conversation.id)
            put("title", conversation.title)
            put("created_at", formatIsoTimestamp(conversation.createdAt))
            put("updated_at", formatIsoTimestamp(conversation.updatedAt))
            put("active_mode", conversation.activeMode)
            put("is_archived", conversation.isArchived)
            put("message_count", messages.size)
            put("messages", messagesArray)
        }

        assertNoSecretLeakage(conversationJson)
        val payloadSha256 = sha256Hex(canonicalJson(JSONObject(conversationJson.toString())))

        val root = JSONObject().apply {
            put("schema_version", CURRENT_CONVERSATION_SCHEMA_VERSION)
            put("format", FORMAT_CONVERSATION_BACKUP)
            put("exported_at", formatIsoTimestamp(now))
            put("source_platform", "ANDROID")
            put("payload_sha256", payloadSha256)
            put("conversation", conversationJson)
        }

        database.backupHistoryDao().insertHistory(
            BackupHistoryEntity(
                operationType = "CONVERSATION_JSON_EXPORT",
                archiveFormat = FORMAT_CONVERSATION_BACKUP,
                schemaVersion = CURRENT_CONVERSATION_SCHEMA_VERSION,
                status = "SUCCESS",
                recordSummaryJson = JSONObject().apply {
                    put("conversationId", conversation.id)
                    put("title", conversation.title)
                    put("messages", messages.size)
                }.toString(),
                checksumSha256 = payloadSha256,
                timestamp = now
            )
        )

        root.toString(2)
    }

    suspend fun inspectBackup(jsonString: String): BackupMetadata? = withContext(Dispatchers.IO) {
        try {
            val root = JSONObject(jsonString)
            val format = root.optString("format")

            if (format == FORMAT_CONVERSATION_BACKUP || (format.isBlank() && root.has("schema_version") && root.has("conversation"))) {
                val schemaVersion = root.optInt("schema_version", 0)
                if (schemaVersion < 1 || schemaVersion > CURRENT_CONVERSATION_SCHEMA_VERSION) {
                    return@withContext null
                }
                val convObj = root.optJSONObject("conversation") ?: return@withContext null
                if (convObj.optString("id").isBlank()) return@withContext null
                val msgArray = convObj.optJSONArray("messages") ?: return@withContext null
                val expectedSha = root.optString("payload_sha256").takeIf { it.isNotBlank() }
                val checksumValid = if (expectedSha != null) {
                    sha256Hex(canonicalJson(convObj)).equals(expectedSha, ignoreCase = true)
                } else {
                    true
                }
                val exportedAt = parseTimestampMillis(root.opt("exported_at"), System.currentTimeMillis())
                return@withContext BackupMetadata(
                    format = FORMAT_CONVERSATION_BACKUP,
                    version = schemaVersion,
                    exportTimestamp = exportedAt,
                    conversationCount = 1,
                    messageCount = msgArray.length(),
                    memoryCount = 0,
                    knowledgeCount = 0,
                    researchCount = 0,
                    checksumValid = checksumValid
                )
            }

            if (format != FORMAT_ATLAS_ARCHIVE && format != FORMAT_LEGACY_MOUSE_ARCHIVE) {
                return@withContext null
            }
            val version = root.optInt("version", 1)
            if (version < 1 || version > CURRENT_ARCHIVE_VERSION) {
                return@withContext null
            }
            val exportedAt = root.optLong("exportedAt", System.currentTimeMillis())

            val data = if (version >= 2 && root.has("data")) root.getJSONObject("data") else root
            val manifest = root.optJSONObject("manifest")
            val expectedSha = manifest?.optString("payloadSha256")?.takeIf { it.isNotBlank() }
            val checksumValid = if (version >= 2 && expectedSha != null) {
                sha256Hex(canonicalJson(data)).equals(expectedSha, ignoreCase = true)
            } else {
                true
            }

            val msgArray = data.optJSONArray("messages")
            val convArray = data.optJSONArray("conversations")
            val inferredConvCount = if (convArray != null) {
                convArray.length()
            } else if (msgArray != null && msgArray.length() > 0) {
                val ids = HashSet<String>()
                for (i in 0 until msgArray.length()) {
                    ids.add(msgArray.getJSONObject(i).optString("conversationId"))
                }
                ids.size
            } else {
                0
            }

            BackupMetadata(
                format = format,
                version = version,
                exportTimestamp = exportedAt,
                conversationCount = inferredConvCount,
                messageCount = msgArray?.length() ?: 0,
                memoryCount = data.optJSONArray("memories")?.length() ?: 0,
                knowledgeCount = data.optJSONArray("knowledge")?.length() ?: 0,
                researchCount = data.optJSONArray("research")?.length() ?: 0,
                connectionCount = data.optJSONArray("toolConnections")?.length() ?: 0,
                deviceCount = data.optJSONArray("deviceRegistry")?.length() ?: 0,
                attachmentCount = data.optJSONArray("attachments")?.length() ?: 0,
                preferenceCount = data.optJSONArray("preferences")?.length() ?: 0,
                modelProfileCount = data.optJSONArray("modelProfiles")?.length() ?: 0,
                checksumValid = checksumValid
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun restoreFromJson(jsonString: String, clearExisting: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        try {
            val root = JSONObject(jsonString)
            val format = root.optString("format")

            if (format == FORMAT_CONVERSATION_BACKUP || (format.isBlank() && root.has("schema_version") && root.has("conversation"))) {
                return@withContext restoreSingleConversationBackup(root, clearExisting, now)
            }

            if (format != FORMAT_ATLAS_ARCHIVE && format != FORMAT_LEGACY_MOUSE_ARCHIVE) {
                return@withContext false
            }
            val version = root.optInt("version", 1)
            if (version < 1 || version > CURRENT_ARCHIVE_VERSION) {
                return@withContext false
            }

            val data = if (version >= 2 && root.has("data")) root.getJSONObject("data") else root
            val manifest = root.optJSONObject("manifest")
            val expectedSha = manifest?.optString("payloadSha256")?.takeIf { it.isNotBlank() }
            if (version >= 2 && expectedSha != null) {
                val actualSha = sha256Hex(canonicalJson(data))
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    database.backupHistoryDao().insertHistory(
                        BackupHistoryEntity(
                            operationType = "JSON_IMPORT",
                            archiveFormat = format,
                            schemaVersion = version,
                            resolutionMode = if (clearExisting) "REPLACE" else "MERGE",
                            status = "FAILED",
                            checksumSha256 = expectedSha,
                            errorMessage = "Manifest SHA-256 mismatch; archive corrupted or tampered.",
                            timestamp = now
                        )
                    )
                    return@withContext false
                }
            }

            var restoredCounts = JSONObject()

            database.withTransaction {
                if (clearExisting) {
                    database.messageDao().deleteAll()
                    database.conversationDao().deleteAll()
                    database.memoryDao().deleteAll()
                    database.knowledgeDao().deleteAll()
                    database.researchDao().deleteAll()
                    database.toolConnectionDao().deleteAll()
                    database.deviceRegistryDao().deleteAll()
                    database.attachmentDao().deleteAll()
                }

                // 1. Restore Conversations first
                val convIds = HashSet<String>()
                val convArray = data.optJSONArray("conversations")
                if (convArray != null) {
                    for (i in 0 until convArray.length()) {
                        val obj = convArray.getJSONObject(i)
                        val cid = obj.getString("id")
                        convIds.add(cid)
                        database.conversationDao().insertConversation(
                            ConversationEntity(
                                id = cid,
                                title = obj.optString("title", "Restored Session"),
                                createdAt = obj.optLong("createdAt", now),
                                updatedAt = obj.optLong("updatedAt", now),
                                activeMode = obj.optString("activeMode", "SEARCH"),
                                isArchived = obj.optBoolean("isArchived", false)
                            )
                        )
                    }
                }

                // 2. Restore Memories
                val memArray = data.optJSONArray("memories")
                if (memArray != null) {
                    for (i in 0 until memArray.length()) {
                        val obj = memArray.getJSONObject(i)
                        database.memoryDao().insertMemory(
                            MemoryEntity(
                                id = obj.getString("id"),
                                category = obj.getString("category"),
                                key = obj.getString("key"),
                                content = obj.getString("content"),
                                importance = obj.optInt("importance", 3),
                                createdAt = obj.optLong("createdAt", now),
                                updatedAt = obj.optLong("updatedAt", now),
                                sourceMode = obj.optString("sourceMode", "SEARCH"),
                                accessCount = obj.optInt("accessCount", 0),
                                lastAccessedAt = if (obj.has("lastAccessedAt") && !obj.isNull("lastAccessedAt")) obj.optLong("lastAccessedAt") else null
                            )
                        )
                    }
                }

                // 3. Restore Knowledge
                val knArray = data.optJSONArray("knowledge")
                if (knArray != null) {
                    for (i in 0 until knArray.length()) {
                        val obj = knArray.getJSONObject(i)
                        database.knowledgeDao().insertKnowledge(
                            KnowledgeEntity(
                                id = obj.getString("id"),
                                title = obj.getString("title"),
                                category = obj.getString("category"),
                                content = obj.getString("content"),
                                tags = obj.optString("tags", ""),
                                isVerified = obj.optBoolean("isVerified", true),
                                createdAt = obj.optLong("createdAt", now),
                                updatedAt = obj.optLong("updatedAt", obj.optLong("createdAt", now)),
                                sourceUri = obj.optString("sourceUri").takeIf { it.isNotBlank() && !obj.isNull("sourceUri") }
                            )
                        )
                    }
                }

                // 4. Restore Research
                val resArray = data.optJSONArray("research")
                if (resArray != null) {
                    for (i in 0 until resArray.length()) {
                        val obj = resArray.getJSONObject(i)
                        database.researchDao().insertResearch(
                            ResearchEntity(
                                id = obj.getString("id"),
                                question = obj.getString("question"),
                                answer = obj.getString("answer"),
                                sourcesJson = obj.optString("sourcesJson", "[]"),
                                publisher = obj.optString("publisher", "ATLAS Archive"),
                                researchTimestamp = obj.optLong("researchTimestamp", now),
                                verificationTimestamp = if (obj.has("verificationTimestamp") && !obj.isNull("verificationTimestamp")) obj.optLong("verificationTimestamp") else null,
                                confidence = obj.optDouble("confidence", 0.9).toFloat(),
                                verificationStatus = obj.optString("verificationStatus", "VERIFIED"),
                                originMode = obj.optString("originMode", "SEARCH")
                            )
                        )
                    }
                }

                // 5. Restore Messages & repair missing conversation headers (critical for v1 compatibility)
                val msgArray = data.optJSONArray("messages")
                if (msgArray != null) {
                    for (i in 0 until msgArray.length()) {
                        val obj = msgArray.getJSONObject(i)
                        val convId = obj.getString("conversationId")
                        val ts = obj.optLong("timestamp", now)
                        if (convId !in convIds && database.conversationDao().getConversationById(convId) == null) {
                            database.conversationDao().insertConversation(
                                ConversationEntity(
                                    id = convId,
                                    title = "Restored Session",
                                    createdAt = ts,
                                    updatedAt = ts,
                                    activeMode = obj.optString("operatingMode", "SEARCH")
                                )
                            )
                        }
                        convIds.add(convId)

                        database.messageDao().insertMessage(
                            MessageEntity(
                                id = obj.getString("id"),
                                conversationId = convId,
                                role = obj.getString("role"),
                                content = obj.getString("content"),
                                providerUsed = obj.optString("providerUsed", "ATLAS Core AI"),
                                isOnline = obj.optBoolean("isOnline", false),
                                timestamp = ts,
                                sourcesJson = obj.optString("sourcesJson", "[]"),
                                confidence = obj.optDouble("confidence", 1.0).toFloat(),
                                operatingMode = obj.optString("operatingMode", "SEARCH"),
                                attachmentIdsJson = obj.optString("attachmentIdsJson", "[]")
                            )
                        )
                    }
                }

                // 6. Restore Tool Connections (credentialKeyId strictly null until re-bound by owner)
                val connArray = data.optJSONArray("toolConnections")
                if (connArray != null) {
                    for (i in 0 until connArray.length()) {
                        val obj = connArray.getJSONObject(i)
                        database.toolConnectionDao().upsertConnection(
                            ToolConnectionEntity(
                                id = obj.getString("id"),
                                name = obj.getString("name"),
                                connectionType = obj.getString("connectionType"),
                                baseUrlOrTarget = obj.getString("baseUrlOrTarget"),
                                authType = obj.optString("authType", "NONE"),
                                credentialKeyId = null,
                                capabilitiesJson = obj.optString("capabilitiesJson", "[]"),
                                allowedPermissionsJson = obj.optString("allowedPermissionsJson", "[]"),
                                isEnabled = obj.optBoolean("isEnabled", true),
                                requiresConfirmation = obj.optBoolean("requiresConfirmation", true),
                                status = obj.optString("status", "CONFIGURED"),
                                lastHealthCheckAt = if (obj.has("lastHealthCheckAt") && !obj.isNull("lastHealthCheckAt")) obj.optLong("lastHealthCheckAt") else null,
                                lastError = obj.optString("lastError").takeIf { it.isNotBlank() && !obj.isNull("lastError") },
                                createdAt = obj.optLong("createdAt", now),
                                updatedAt = obj.optLong("updatedAt", now)
                            )
                        )
                    }
                }

                // 7. Restore Device Registry (credentialKeyId strictly null)
                val devArray = data.optJSONArray("deviceRegistry")
                if (devArray != null) {
                    for (i in 0 until devArray.length()) {
                        val obj = devArray.getJSONObject(i)
                        database.deviceRegistryDao().upsertDevice(
                            DeviceRegistryEntity(
                                id = obj.getString("id"),
                                deviceName = obj.getString("deviceName"),
                                platform = obj.getString("platform"),
                                role = obj.getString("role"),
                                transportType = obj.optString("transportType", "MANUAL"),
                                endpointAddress = obj.optString("endpointAddress").takeIf { it.isNotBlank() && !obj.isNull("endpointAddress") },
                                trustStatus = obj.optString("trustStatus", "PENDING"),
                                capabilitiesJson = obj.optString("capabilitiesJson", "[]"),
                                syncMemoriesEnabled = obj.optBoolean("syncMemoriesEnabled", false),
                                syncConversationsEnabled = obj.optBoolean("syncConversationsEnabled", false),
                                credentialKeyId = null,
                                lastSeenAt = if (obj.has("lastSeenAt") && !obj.isNull("lastSeenAt")) obj.optLong("lastSeenAt") else null,
                                createdAt = obj.optLong("createdAt", now),
                                updatedAt = obj.optLong("updatedAt", now)
                            )
                        )
                    }
                }

                // 8. Restore Attachments Metadata
                val attArray = data.optJSONArray("attachments")
                if (attArray != null) {
                    for (i in 0 until attArray.length()) {
                        val obj = attArray.getJSONObject(i)
                        database.attachmentDao().upsertAttachment(
                            AttachmentEntity(
                                id = obj.getString("id"),
                                ownerType = obj.getString("ownerType"),
                                ownerId = obj.optString("ownerId").takeIf { it.isNotBlank() && !obj.isNull("ownerId") },
                                fileName = obj.getString("fileName"),
                                mimeType = obj.getString("mimeType"),
                                mediaCategory = obj.getString("mediaCategory"),
                                localRelativePath = obj.getString("localRelativePath"),
                                sizeBytes = obj.optLong("sizeBytes", 0L),
                                sha256 = obj.getString("sha256"),
                                isMissing = obj.optBoolean("isMissing", false),
                                createdAt = obj.optLong("createdAt", now)
                            )
                        )
                    }
                }

                // 9. Restore Model Profiles metadata (no secrets)
                val modelArray = data.optJSONArray("modelProfiles")
                if (modelArray != null) {
                    for (i in 0 until modelArray.length()) {
                        val obj = modelArray.getJSONObject(i)
                        database.modelProfileDao().upsertModel(
                            ModelProfileEntity(
                                id = obj.getString("id"),
                                displayName = obj.getString("displayName"),
                                providerType = obj.getString("providerType"),
                                family = obj.optString("family", ""),
                                architecture = obj.optString("architecture", ""),
                                parameterCount = obj.optString("parameterCount", ""),
                                quantization = obj.optString("quantization", ""),
                                supportsText = obj.optBoolean("supportsText", true),
                                supportsVision = obj.optBoolean("supportsVision", false),
                                supportsAudio = obj.optBoolean("supportsAudio", false),
                                supportsTools = obj.optBoolean("supportsTools", false),
                                contextWindow = obj.optInt("contextWindow", 2048),
                                minRamMb = obj.optLong("minRamMb", 0L),
                                fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                                localRelativePath = obj.optString("localRelativePath").takeIf { it.isNotBlank() && !obj.isNull("localRelativePath") },
                                downloadUrl = obj.optString("downloadUrl").takeIf { it.isNotBlank() && !obj.isNull("downloadUrl") },
                                expectedSha256 = obj.optString("expectedSha256").takeIf { it.isNotBlank() && !obj.isNull("expectedSha256") },
                                actualSha256 = obj.optString("actualSha256").takeIf { it.isNotBlank() && !obj.isNull("actualSha256") },
                                isChecksumVerified = if (obj.has("isChecksumVerified") && !obj.isNull("isChecksumVerified")) obj.optBoolean("isChecksumVerified") else null,
                                runtimeStatus = obj.optString("runtimeStatus", "NOT_DOWNLOADED"),
                                endpointUrl = obj.optString("endpointUrl").takeIf { it.isNotBlank() && !obj.isNull("endpointUrl") },
                                modelIdentifier = obj.optString("modelIdentifier").takeIf { it.isNotBlank() && !obj.isNull("modelIdentifier") },
                                credentialKeyId = null,
                                isPreferred = obj.optBoolean("isPreferred", false),
                                updatedAt = obj.optLong("updatedAt", now)
                            )
                        )
                    }
                }

                // 10. Restore Exportable Non-Secret App Preferences
                val prefArray = data.optJSONArray("preferences")
                if (prefArray != null) {
                    for (i in 0 until prefArray.length()) {
                        val obj = prefArray.getJSONObject(i)
                        val key = obj.getString("prefKey")
                        if (isSafeExportablePrefKey(key)) {
                            database.appPreferenceDao().upsertPreference(
                                AppPreferenceEntity(
                                    prefKey = key,
                                    prefValue = obj.getString("prefValue"),
                                    valueType = obj.optString("valueType", "STRING"),
                                    scope = obj.optString("scope", "CORE"),
                                    isExportable = true,
                                    updatedAt = obj.optLong("updatedAt", now)
                                )
                            )
                        }
                    }
                }

                restoredCounts = JSONObject().apply {
                    put("conversations", convIds.size)
                    put("messages", msgArray?.length() ?: 0)
                    put("memories", memArray?.length() ?: 0)
                    put("knowledge", knArray?.length() ?: 0)
                    put("research", resArray?.length() ?: 0)
                    put("toolConnections", connArray?.length() ?: 0)
                    put("deviceRegistry", devArray?.length() ?: 0)
                    put("attachments", attArray?.length() ?: 0)
                    put("preferences", prefArray?.length() ?: 0)
                }

                database.securityDao().insertAuditLog(
                    SecurityAuditEntity(
                        action = "RESTORE_DATABASE",
                        operatingMode = "INTELLIGENT",
                        status = "AUTHORIZED",
                        details = "Restored $format v$version (clearExisting=$clearExisting)"
                    )
                )

                database.backupHistoryDao().insertHistory(
                    BackupHistoryEntity(
                        id = UUID.randomUUID().toString(),
                        operationType = "JSON_IMPORT",
                        archiveFormat = format,
                        schemaVersion = version,
                        resolutionMode = if (clearExisting) "REPLACE" else "MERGE",
                        status = "SUCCESS",
                        recordSummaryJson = restoredCounts.toString(),
                        checksumSha256 = expectedSha,
                        timestamp = now
                    )
                )
            }

            true
        } catch (e: Exception) {
            try {
                database.backupHistoryDao().insertHistory(
                    BackupHistoryEntity(
                        operationType = "JSON_IMPORT",
                        archiveFormat = FORMAT_ATLAS_ARCHIVE,
                        schemaVersion = CURRENT_ARCHIVE_VERSION,
                        resolutionMode = if (clearExisting) "REPLACE" else "MERGE",
                        status = "ROLLED_BACK",
                        errorMessage = e.localizedMessage ?: e.javaClass.simpleName,
                        timestamp = now
                    )
                )
            } catch (_: Exception) {
            }
            false
        }
    }

    private suspend fun restoreSingleConversationBackup(
        root: JSONObject,
        clearExisting: Boolean,
        now: Long
    ): Boolean {
        val schemaVersion = root.optInt("schema_version", 0)
        if (schemaVersion < 1 || schemaVersion > CURRENT_CONVERSATION_SCHEMA_VERSION) {
            return false
        }
        val convObj = root.optJSONObject("conversation") ?: return false
        val convId = convObj.optString("id").takeIf { it.isNotBlank() } ?: return false
        val msgArray = convObj.optJSONArray("messages") ?: return false

        val expectedSha = root.optString("payload_sha256").takeIf { it.isNotBlank() }
        if (expectedSha != null) {
            val actualSha = sha256Hex(canonicalJson(convObj))
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                database.backupHistoryDao().insertHistory(
                    BackupHistoryEntity(
                        operationType = "CONVERSATION_JSON_IMPORT",
                        archiveFormat = FORMAT_CONVERSATION_BACKUP,
                        schemaVersion = schemaVersion,
                        resolutionMode = if (clearExisting) "REPLACE" else "MERGE",
                        status = "FAILED",
                        checksumSha256 = expectedSha,
                        errorMessage = "Conversation backup SHA-256 mismatch.",
                        timestamp = now
                    )
                )
                return false
            }
        }

        database.withTransaction {
            if (clearExisting) {
                database.messageDao().deleteAll()
                database.conversationDao().deleteAll()
                database.memoryDao().deleteAll()
                database.knowledgeDao().deleteAll()
                database.researchDao().deleteAll()
                database.toolConnectionDao().deleteAll()
                database.deviceRegistryDao().deleteAll()
                database.attachmentDao().deleteAll()
            } else {
                // Ensure the restored conversation snapshot reflects exact backup message state without duplicates
                database.messageDao().deleteMessagesForConversation(convId)
            }

            val createdAt = parseTimestampMillis(convObj.opt("created_at"), now)
            val updatedAt = parseTimestampMillis(convObj.opt("updated_at"), now)
            database.conversationDao().insertConversation(
                ConversationEntity(
                    id = convId,
                    title = convObj.optString("title", "Restored Conversation"),
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                    activeMode = convObj.optString("active_mode", "SEARCH"),
                    isArchived = convObj.optBoolean("is_archived", false)
                )
            )

            for (i in 0 until msgArray.length()) {
                val obj = msgArray.getJSONObject(i)
                val sourcesJson = obj.optJSONArray("sources")?.toString()
                    ?: obj.optString("sourcesJson", "[]")
                database.messageDao().insertMessage(
                    MessageEntity(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        conversationId = convId,
                        role = obj.getString("role"),
                        content = obj.getString("content"),
                        providerUsed = obj.optString("provider_used", obj.optString("providerUsed", "ATLAS Core AI")),
                        isOnline = obj.optBoolean("is_online", obj.optBoolean("isOnline", false)),
                        timestamp = parseTimestampMillis(obj.opt("timestamp"), createdAt + i),
                        sourcesJson = sourcesJson,
                        confidence = obj.optDouble("confidence", 1.0).toFloat(),
                        operatingMode = obj.optString("operating_mode", obj.optString("operatingMode", "SEARCH")),
                        attachmentIdsJson = obj.optString("attachmentIdsJson", "[]")
                    )
                )
            }

            database.securityDao().insertAuditLog(
                SecurityAuditEntity(
                    action = "RESTORE_CONVERSATION_BACKUP",
                    operatingMode = "INTELLIGENT",
                    status = "AUTHORIZED",
                    details = "Restored conversation '$convId' (${msgArray.length()} messages, schema v$schemaVersion)"
                )
            )

            database.backupHistoryDao().insertHistory(
                BackupHistoryEntity(
                    id = UUID.randomUUID().toString(),
                    operationType = "CONVERSATION_JSON_IMPORT",
                    archiveFormat = FORMAT_CONVERSATION_BACKUP,
                    schemaVersion = schemaVersion,
                    resolutionMode = if (clearExisting) "REPLACE" else "MERGE",
                    status = "SUCCESS",
                    recordSummaryJson = JSONObject().apply {
                        put("conversationId", convId)
                        put("messages", msgArray.length())
                    }.toString(),
                    checksumSha256 = expectedSha,
                    timestamp = now
                )
            )
        }
        return true
    }

    companion object {
        const val FORMAT_ATLAS_ARCHIVE = "ATLAS_BACKUP_ARCHIVE"
        const val FORMAT_LEGACY_MOUSE_ARCHIVE = "MOUSE_BACKUP_ARCHIVE"
        const val FORMAT_CONVERSATION_BACKUP = "ATLAS_CONVERSATION_BACKUP"
        const val CURRENT_ARCHIVE_VERSION = 2
        const val CURRENT_DB_SCHEMA_VERSION = 2
        const val CURRENT_CONVERSATION_SCHEMA_VERSION = 1

        private val blockedSecretKeyPattern = Regex("(?i)(api_?key|secret|token|password|private_?key|credential)")

        fun isSafeExportablePrefKey(key: String): Boolean {
            return !blockedSecretKeyPattern.containsMatchIn(key)
        }

        fun suggestedConversationBackupFileName(
            nowMillis: Long = System.currentTimeMillis(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            val dateStr = DateTimeFormatter.ISO_LOCAL_DATE.withZone(zoneId).format(Instant.ofEpochMilli(nowMillis))
            return "ATLAS_Conversation_${dateStr}.json"
        }

        fun formatIsoTimestamp(epochMillis: Long): String {
            return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMillis))
        }

        fun parseTimestampMillis(value: Any?, fallback: Long): Long {
            return when (value) {
                is Number -> value.toLong()
                is String -> runCatching { Instant.parse(value.trim()).toEpochMilli() }.getOrElse { fallback }
                else -> fallback
            }
        }

        private fun assertNoSecretLeakage(data: JSONObject) {
            val serialized = data.toString()
            check(!serialized.contains("MOUSE_ENCRYPTION_KEY")) {
                "Security violation: Keystore alias reference attempted in backup export"
            }
            check(!serialized.contains("mouse_secure_storage")) {
                "Security violation: Secure preference container reference attempted in backup export"
            }
            check(!serialized.contains("credentialKeyId")) {
                "Security violation: credentialKeyId attempted in backup export"
            }
        }

        fun canonicalJson(value: Any?): String {
            return when (value) {
                is JSONObject -> {
                    val sortedKeys = value.keys().asSequence().toList().sorted()
                    sortedKeys.joinToString(prefix = "{", postfix = "}", separator = ",") { k ->
                        "${JSONObject.quote(k)}:${canonicalJson(value.get(k))}"
                    }
                }
                is JSONArray -> {
                    (0 until value.length()).joinToString(prefix = "[", postfix = "]", separator = ",") { idx ->
                        canonicalJson(value.get(idx))
                    }
                }
                JSONObject.NULL, null -> "null"
                is String -> JSONObject.quote(value)
                is Number, is Boolean -> value.toString()
                else -> JSONObject.quote(value.toString())
            }
        }

        fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
