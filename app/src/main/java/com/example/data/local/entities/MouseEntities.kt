package com.example.data.local.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["updatedAt"], name = "idx_conversations_updated")
    ]
)
data class ConversationEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "SEARCH")
    val activeMode: String = "SEARCH",
    @ColumnInfo(defaultValue = "0")
    val isArchived: Boolean = false
)

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["conversationId", "timestamp"], name = "idx_messages_conv_time")
    ]
)
data class MessageEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val conversationId: String,
    val role: String, // "user", "assistant", "system", "tool"
    val content: String,
    val providerUsed: String = "ATLAS Local Core",
    val isOnline: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val sourcesJson: String = "[]",
    val confidence: Float = 1.0f,
    @ColumnInfo(defaultValue = "SEARCH")
    val operatingMode: String = "SEARCH",
    @ColumnInfo(defaultValue = "[]")
    val attachmentIdsJson: String = "[]"
)

@Entity(
    tableName = "memories",
    indices = [
        Index(value = ["category"], name = "idx_memories_category"),
        Index(value = ["key"], name = "idx_memories_key"),
        Index(value = ["importance", "updatedAt"], name = "idx_memories_rank")
    ]
)
data class MemoryEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val category: String, // "PERSONAL_FACT", "PREFERENCE", "PROJECT", "EVENT", "CONVERSATION_SUMMARY", "CORRECTION"
    val key: String,
    val content: String,
    val importance: Int = 3, // 1 to 5
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "SEARCH")
    val sourceMode: String = "SEARCH",
    @ColumnInfo(defaultValue = "0")
    val accessCount: Int = 0,
    val lastAccessedAt: Long? = null
)

@Fts4(contentEntity = MemoryEntity::class)
@Entity(tableName = "memories_fts")
data class MemoryFtsEntity(
    val category: String,
    val key: String,
    val content: String
)

@Entity(
    tableName = "knowledge_base",
    indices = [
        Index(value = ["category"], name = "idx_knowledge_category")
    ]
)
data class KnowledgeEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val category: String,
    val content: String,
    val tags: String = "",
    val isVerified: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "0")
    val updatedAt: Long = 0L,
    val sourceUri: String? = null
)

@Entity(
    tableName = "research_records",
    indices = [
        Index(value = ["researchTimestamp"], name = "idx_research_time")
    ]
)
data class ResearchEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val question: String,
    val answer: String,
    val sourcesJson: String = "[]",
    val publisher: String = "ATLAS Research Engine",
    val researchTimestamp: Long = System.currentTimeMillis(),
    val verificationTimestamp: Long? = null,
    val confidence: Float = 0.95f,
    val verificationStatus: String = "VERIFIED", // "VERIFIED", "UNVERIFIED", "CONFLICTING"
    @ColumnInfo(defaultValue = "SEARCH")
    val originMode: String = "SEARCH"
)

@Entity(
    tableName = "security_audit_logs",
    indices = [
        Index(value = ["timestamp", "status"], name = "idx_audit_time_status")
    ]
)
data class SecurityAuditEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val action: String,
    val operatingMode: String, // "CONTROLLED", "INTELLIGENT", "AUTONOMOUS", or ATLAS mode context
    val status: String, // "AUTHORIZED", "BLOCKED", "CONFIRMED_BY_USER", "SYSTEM_DENIED", "FAILED", "ROLLED_BACK"
    val details: String,
    @ColumnInfo(defaultValue = "SECURITY")
    val category: String = "SECURITY"
)
