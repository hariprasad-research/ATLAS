package com.example.data.repository

import android.content.Context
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
import com.example.data.local.entities.ToolExecutionLogEntity
import com.example.data.local.files.LocalAttachmentStore
import kotlinx.coroutines.flow.Flow
import java.io.InputStream

/**
 * Single unified data layer shared across SEARCH, CONNECTION, and FULL_ACCESS modes.
 * Room / SQLite is the authoritative structured store; large binaries live in LocalAttachmentStore
 * and models directory; API credentials remain isolated in AndroidKeyStore.
 */
class AtlasDataContainer(
    context: Context,
    val database: AppDatabase = AppDatabase.getInstance(context)
) {
    val attachmentStore = LocalAttachmentStore(context.applicationContext)

    val conversations = ConversationRepository(database, attachmentStore)
    val knowledge = MemoryKnowledgeRepository(database)
    val models = ModelProfileRepository(database)
    val connections = ToolConnectionRepository(database)
    val devices = DeviceRegistryRepository(database)
    val auditAndPreferences = AuditPreferenceRepository(database)
}

class ConversationRepository(
    private val database: AppDatabase,
    private val attachmentStore: LocalAttachmentStore
) {
    fun observeConversations(): Flow<List<ConversationEntity>> =
        database.conversationDao().getAllConversations()

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        database.messageDao().getMessagesForConversation(conversationId)

    suspend fun getConversation(id: String): ConversationEntity? =
        database.conversationDao().getConversationById(id)

    suspend fun getRecentMessages(conversationId: String, limit: Int = 10): List<MessageEntity> =
        database.messageDao().getMessagesList(conversationId).takeLast(limit)

    suspend fun upsertConversation(conversation: ConversationEntity) =
        database.conversationDao().insertConversation(conversation)

    suspend fun appendMessage(message: MessageEntity, mode: String? = null) {
        database.withTransaction {
            database.messageDao().insertMessage(message)
            val conv = database.conversationDao().getConversationById(message.conversationId)
            if (conv != null) {
                database.conversationDao().updateConversation(
                    conv.copy(
                        updatedAt = message.timestamp,
                        activeMode = mode ?: conv.activeMode
                    )
                )
            }
        }
    }

    suspend fun deleteConversationWithMessages(conversationId: String) {
        database.withTransaction {
            database.messageDao().deleteMessagesForConversation(conversationId)
            database.conversationDao().deleteConversation(conversationId)
        }
    }

    suspend fun attachFile(
        input: InputStream,
        fileName: String,
        mimeType: String,
        mediaCategory: String,
        ownerType: String,
        ownerId: String? = null
    ): AttachmentEntity {
        val entity = attachmentStore.storeStream(input, fileName, mimeType, mediaCategory, ownerType, ownerId)
        database.attachmentDao().upsertAttachment(entity)
        return entity
    }

    suspend fun verifyAttachments(): List<AttachmentEntity> {
        val all = database.attachmentDao().getAllAttachmentsList()
        for (att in all) {
            val missing = attachmentStore.resolveFile(att) == null
            if (att.isMissing != missing) {
                database.attachmentDao().updateMissingFlag(att.id, missing)
            }
        }
        return database.attachmentDao().getAllAttachmentsList()
    }
}

class MemoryKnowledgeRepository(private val database: AppDatabase) {
    fun observeMemories(): Flow<List<MemoryEntity>> = database.memoryDao().getAllMemories()
    fun observeKnowledge(): Flow<List<KnowledgeEntity>> = database.knowledgeDao().getAllKnowledge()
    fun observeResearch(): Flow<List<ResearchEntity>> = database.researchDao().getAllResearch()

    suspend fun searchMemoriesSmart(query: String, limit: Int = 5): List<MemoryEntity> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()

        // Try FTS4 token query first; safely fall back to LIKE search if syntax is special
        val ftsTokens = trimmed
            .replace(Regex("[^a-zA-Z0-9_ ]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
            .take(5)

        val ftsMatches = if (ftsTokens.isNotEmpty()) {
            try {
                val ftsQuery = ftsTokens.joinToString(" OR ") { "$it*" }
                database.memoryDao().searchMemoriesFts(ftsQuery)
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val likeMatches = database.memoryDao().searchMemories(trimmed.take(35))
        return (ftsMatches + likeMatches).distinctBy { it.id }.take(limit)
    }

    suspend fun saveMemory(memory: MemoryEntity) = database.memoryDao().insertMemory(memory)
    suspend fun deleteMemory(id: String) = database.memoryDao().deleteMemory(id)
    suspend fun saveKnowledge(knowledge: KnowledgeEntity) = database.knowledgeDao().insertKnowledge(knowledge)
    suspend fun deleteKnowledge(id: String) = database.knowledgeDao().deleteKnowledge(id)
    suspend fun saveResearch(research: ResearchEntity) = database.researchDao().insertResearch(research)
    suspend fun updateResearch(research: ResearchEntity) = database.researchDao().updateResearch(research)
}

class ModelProfileRepository(private val database: AppDatabase) {
    fun observeModels(): Flow<List<ModelProfileEntity>> = database.modelProfileDao().getAllModels()
    suspend fun getAllModels(): List<ModelProfileEntity> = database.modelProfileDao().getAllModelsList()
    suspend fun getModel(id: String): ModelProfileEntity? = database.modelProfileDao().getModelById(id)
    suspend fun upsertModel(model: ModelProfileEntity) = database.modelProfileDao().upsertModel(model)
}

class ToolConnectionRepository(private val database: AppDatabase) {
    fun observeConnections(): Flow<List<ToolConnectionEntity>> = database.toolConnectionDao().getAllConnections()
    fun observeExecutionLogs(): Flow<List<ToolExecutionLogEntity>> = database.toolExecutionLogDao().getAllLogs()
    suspend fun getEnabledConnections(): List<ToolConnectionEntity> = database.toolConnectionDao().getEnabledConnections()
    suspend fun upsertConnection(connection: ToolConnectionEntity) = database.toolConnectionDao().upsertConnection(connection)
    suspend fun deleteConnection(id: String) = database.toolConnectionDao().deleteConnection(id)
    suspend fun logExecution(log: ToolExecutionLogEntity) = database.toolExecutionLogDao().insertLog(log)
}

class DeviceRegistryRepository(private val database: AppDatabase) {
    fun observeDevices(): Flow<List<DeviceRegistryEntity>> = database.deviceRegistryDao().getAllDevices()
    suspend fun getAllDevices(): List<DeviceRegistryEntity> = database.deviceRegistryDao().getAllDevicesList()
    suspend fun upsertDevice(device: DeviceRegistryEntity) = database.deviceRegistryDao().upsertDevice(device)
    suspend fun deleteDevice(id: String) = database.deviceRegistryDao().deleteDevice(id)
}

class AuditPreferenceRepository(private val database: AppDatabase) {
    fun observeAuditLogs(): Flow<List<SecurityAuditEntity>> = database.securityDao().getAllAuditLogs()
    fun observeBackupHistory(): Flow<List<BackupHistoryEntity>> = database.backupHistoryDao().getAllHistory()
    fun observePreferences(): Flow<List<AppPreferenceEntity>> = database.appPreferenceDao().getAllPreferences()

    suspend fun logSecurityEvent(event: SecurityAuditEntity) = database.securityDao().insertAuditLog(event)
    suspend fun logBackupEvent(entry: BackupHistoryEntity) = database.backupHistoryDao().insertHistory(entry)
    suspend fun setPreference(pref: AppPreferenceEntity) = database.appPreferenceDao().upsertPreference(pref)
    suspend fun getPreference(key: String): AppPreferenceEntity? = database.appPreferenceDao().getPreference(key)
}
