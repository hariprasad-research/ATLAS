package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.dao.AppPreferenceDao
import com.example.data.local.dao.AttachmentDao
import com.example.data.local.dao.BackupHistoryDao
import com.example.data.local.dao.ConversationDao
import com.example.data.local.dao.DeviceRegistryDao
import com.example.data.local.dao.KnowledgeDao
import com.example.data.local.dao.MemoryDao
import com.example.data.local.dao.MessageDao
import com.example.data.local.dao.ModelProfileDao
import com.example.data.local.dao.ResearchDao
import com.example.data.local.dao.SecurityDao
import com.example.data.local.dao.ToolConnectionDao
import com.example.data.local.dao.ToolExecutionLogDao
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.AttachmentEntity
import com.example.data.local.entities.BackupHistoryEntity
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.DeviceRegistryEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.MemoryFtsEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ModelProfileEntity
import com.example.data.local.entities.ResearchEntity
import com.example.data.local.entities.SecurityAuditEntity
import com.example.data.local.entities.ToolConnectionEntity
import com.example.data.local.entities.ToolExecutionLogEntity
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        MemoryEntity::class,
        MemoryFtsEntity::class,
        KnowledgeEntity::class,
        ResearchEntity::class,
        SecurityAuditEntity::class,
        ModelProfileEntity::class,
        ToolConnectionEntity::class,
        ToolExecutionLogEntity::class,
        DeviceRegistryEntity::class,
        AttachmentEntity::class,
        AppPreferenceEntity::class,
        BackupHistoryEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun memoryDao(): MemoryDao
    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun researchDao(): ResearchDao
    abstract fun securityDao(): SecurityDao
    abstract fun modelProfileDao(): ModelProfileDao
    abstract fun toolConnectionDao(): ToolConnectionDao
    abstract fun toolExecutionLogDao(): ToolExecutionLogDao
    abstract fun deviceRegistryDao(): DeviceRegistryDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun appPreferenceDao(): AppPreferenceDao
    abstract fun backupHistoryDao(): BackupHistoryDao

    companion object {
        const val DATABASE_NAME = "mouse_os_db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        @Volatile
        private var pendingSeedJob: Job? = null

        suspend fun awaitInitialSeed() {
            pendingSeedJob?.join()
        }

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Extend preserved tables non-destructively with safe defaults
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `activeMode` TEXT NOT NULL DEFAULT 'SEARCH'")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `isArchived` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_conversations_updated` ON `conversations` (`updatedAt`)")

                db.execSQL("ALTER TABLE `messages` ADD COLUMN `operatingMode` TEXT NOT NULL DEFAULT 'SEARCH'")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `attachmentIdsJson` TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_messages_conv_time` ON `messages` (`conversationId`, `timestamp`)")

                // Repair any orphaned messages from legacy v1 archives so zero messages are orphaned
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `conversations` (`id`, `title`, `createdAt`, `updatedAt`, `activeMode`, `isArchived`)
                    SELECT DISTINCT m.`conversationId`,
                           'Recovered Session',
                           MIN(m.`timestamp`),
                           MAX(m.`timestamp`),
                           'SEARCH',
                           0
                    FROM `messages` m
                    LEFT JOIN `conversations` c ON m.`conversationId` = c.`id`
                    WHERE c.`id` IS NULL
                    GROUP BY m.`conversationId`
                    """.trimIndent()
                )

                db.execSQL("ALTER TABLE `memories` ADD COLUMN `sourceMode` TEXT NOT NULL DEFAULT 'SEARCH'")
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `accessCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `lastAccessedAt` INTEGER")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_memories_category` ON `memories` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_memories_key` ON `memories` (`key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_memories_rank` ON `memories` (`importance`, `updatedAt`)")

                // FTS4 virtual table + sync triggers for MemoryEntity
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `memories_fts` USING FTS4(`category` TEXT NOT NULL, `key` TEXT NOT NULL, `content` TEXT NOT NULL, content=`memories`)"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_BEFORE_UPDATE BEFORE UPDATE ON `memories` BEGIN DELETE FROM `memories_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_BEFORE_DELETE BEFORE DELETE ON `memories` BEGIN DELETE FROM `memories_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_AFTER_UPDATE AFTER UPDATE ON `memories` BEGIN INSERT INTO `memories_fts`(`docid`, `category`, `key`, `content`) VALUES (NEW.`rowid`, NEW.`category`, NEW.`key`, NEW.`content`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_AFTER_INSERT AFTER INSERT ON `memories` BEGIN INSERT INTO `memories_fts`(`docid`, `category`, `key`, `content`) VALUES (NEW.`rowid`, NEW.`category`, NEW.`key`, NEW.`content`); END"
                )
                db.execSQL("INSERT INTO `memories_fts`(`memories_fts`) VALUES('rebuild')")

                db.execSQL("ALTER TABLE `knowledge_base` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `knowledge_base` ADD COLUMN `sourceUri` TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_knowledge_category` ON `knowledge_base` (`category`)")

                db.execSQL("ALTER TABLE `research_records` ADD COLUMN `originMode` TEXT NOT NULL DEFAULT 'SEARCH'")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_research_time` ON `research_records` (`researchTimestamp`)")

                db.execSQL("ALTER TABLE `security_audit_logs` ADD COLUMN `category` TEXT NOT NULL DEFAULT 'SECURITY'")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_audit_time_status` ON `security_audit_logs` (`timestamp`, `status`)")

                // 2. Create 7 new ATLAS Hybrid v2 tables
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `model_profiles` (
                        `id` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `providerType` TEXT NOT NULL,
                        `family` TEXT NOT NULL DEFAULT '',
                        `architecture` TEXT NOT NULL DEFAULT '',
                        `parameterCount` TEXT NOT NULL DEFAULT '',
                        `quantization` TEXT NOT NULL DEFAULT '',
                        `supportsText` INTEGER NOT NULL DEFAULT 1,
                        `supportsVision` INTEGER NOT NULL DEFAULT 0,
                        `supportsAudio` INTEGER NOT NULL DEFAULT 0,
                        `supportsTools` INTEGER NOT NULL DEFAULT 0,
                        `contextWindow` INTEGER NOT NULL DEFAULT 2048,
                        `minRamMb` INTEGER NOT NULL DEFAULT 0,
                        `fileSizeBytes` INTEGER NOT NULL DEFAULT 0,
                        `localRelativePath` TEXT,
                        `downloadUrl` TEXT,
                        `expectedSha256` TEXT,
                        `actualSha256` TEXT,
                        `isChecksumVerified` INTEGER,
                        `runtimeStatus` TEXT NOT NULL DEFAULT 'NOT_DOWNLOADED',
                        `endpointUrl` TEXT,
                        `modelIdentifier` TEXT,
                        `credentialKeyId` TEXT,
                        `lastLoadTimeMs` INTEGER,
                        `lastTokensPerSec` REAL,
                        `lastPeakRamMb` INTEGER,
                        `isPreferred` INTEGER NOT NULL DEFAULT 0,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_model_profiles_provider` ON `model_profiles` (`providerType`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tool_connections` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `connectionType` TEXT NOT NULL,
                        `baseUrlOrTarget` TEXT NOT NULL,
                        `authType` TEXT NOT NULL DEFAULT 'NONE',
                        `credentialKeyId` TEXT,
                        `capabilitiesJson` TEXT NOT NULL DEFAULT '[]',
                        `allowedPermissionsJson` TEXT NOT NULL DEFAULT '[]',
                        `isEnabled` INTEGER NOT NULL DEFAULT 1,
                        `requiresConfirmation` INTEGER NOT NULL DEFAULT 1,
                        `status` TEXT NOT NULL DEFAULT 'DISCONNECTED',
                        `lastHealthCheckAt` INTEGER,
                        `lastError` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_tool_connections_type` ON `tool_connections` (`connectionType`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tool_execution_logs` (
                        `id` TEXT NOT NULL,
                        `connectionId` TEXT,
                        `toolName` TEXT NOT NULL,
                        `operatingMode` TEXT NOT NULL,
                        `requestSummary` TEXT NOT NULL,
                        `responseSummary` TEXT,
                        `status` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL DEFAULT 0,
                        `requiresConfirmation` INTEGER NOT NULL DEFAULT 1,
                        `wasConfirmedByUser` INTEGER NOT NULL DEFAULT 0,
                        `executedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`connectionId`) REFERENCES `tool_connections`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_tool_logs_connection` ON `tool_execution_logs` (`connectionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_tool_logs_executed` ON `tool_execution_logs` (`executedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `device_registry` (
                        `id` TEXT NOT NULL,
                        `deviceName` TEXT NOT NULL,
                        `platform` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `transportType` TEXT NOT NULL DEFAULT 'MANUAL',
                        `endpointAddress` TEXT,
                        `trustStatus` TEXT NOT NULL DEFAULT 'PENDING',
                        `capabilitiesJson` TEXT NOT NULL DEFAULT '[]',
                        `syncMemoriesEnabled` INTEGER NOT NULL DEFAULT 0,
                        `syncConversationsEnabled` INTEGER NOT NULL DEFAULT 0,
                        `credentialKeyId` TEXT,
                        `lastSeenAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `attachments` (
                        `id` TEXT NOT NULL,
                        `ownerType` TEXT NOT NULL,
                        `ownerId` TEXT,
                        `fileName` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `mediaCategory` TEXT NOT NULL,
                        `localRelativePath` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL DEFAULT 0,
                        `sha256` TEXT NOT NULL,
                        `isMissing` INTEGER NOT NULL DEFAULT 0,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_attachments_owner` ON `attachments` (`ownerType`, `ownerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_attachments_sha256` ON `attachments` (`sha256`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_preferences` (
                        `prefKey` TEXT NOT NULL,
                        `prefValue` TEXT NOT NULL,
                        `valueType` TEXT NOT NULL DEFAULT 'STRING',
                        `scope` TEXT NOT NULL DEFAULT 'CORE',
                        `isExportable` INTEGER NOT NULL DEFAULT 1,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`prefKey`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `backup_history` (
                        `id` TEXT NOT NULL,
                        `operationType` TEXT NOT NULL,
                        `archiveFormat` TEXT NOT NULL,
                        `schemaVersion` INTEGER NOT NULL,
                        `resolutionMode` TEXT,
                        `status` TEXT NOT NULL,
                        `recordSummaryJson` TEXT NOT NULL DEFAULT '{}',
                        `checksumSha256` TEXT,
                        `errorMessage` TEXT,
                        `timestamp` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )

                // 3. Seed baseline model profiles non-destructively (INSERT OR IGNORE)
                val now = System.currentTimeMillis()
                seedDefaultModelProfilesSql(db, now)

                // 4. Record schema upgrade event in security_audit_logs
                db.execSQL(
                    """
                    INSERT INTO `security_audit_logs` (`id`, `timestamp`, `action`, `operatingMode`, `status`, `details`, `category`)
                    VALUES ('${UUID.randomUUID()}', $now, 'DB_MIGRATION_1_2', 'SYSTEM', 'AUTHORIZED', 'Upgraded mouse_os_db cleanly from v1 to ATLAS Hybrid v2 with zero record loss.', 'SECURITY')
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .addCallback(DatabaseCallback())
                    .build()
                INSTANCE = instance
                instance
            }
        }

        @Synchronized
        fun closeAndResetInstance() {
            pendingSeedJob?.cancel()
            pendingSeedJob = null
            INSTANCE?.close()
            INSTANCE = null
        }

        /**
         * Synchronizes existing non-secret SharedPreferences into app_preferences idempotently.
         * Never accesses or exports AndroidKeyStore or mouse_secure_storage.
         */
        suspend fun syncLegacyPreferencesToRoom(context: Context, db: AppDatabase) {
            val now = System.currentTimeMillis()
            val dao = db.appPreferenceDao()
            val appCtx = context.applicationContext

            suspend fun upsertIfPresent(key: String, value: String, type: String, scope: String) {
                if (dao.getPreference(key) == null) {
                    dao.upsertPreference(
                        AppPreferenceEntity(
                            prefKey = key,
                            prefValue = value,
                            valueType = type,
                            scope = scope,
                            isExportable = true,
                            updatedAt = now
                        )
                    )
                }
            }

            val enginePrefs = appCtx.getSharedPreferences("mouse_engine_prefs", Context.MODE_PRIVATE)
            upsertIfPresent(
                "preferred_provider",
                enginePrefs.getString("preferred_provider", "local_core") ?: "local_core",
                "STRING",
                "PROVIDER"
            )

            val openAiPrefs = appCtx.getSharedPreferences("mouse_openai_prefs", Context.MODE_PRIVATE)
            upsertIfPresent(
                "openai_endpoint_url",
                openAiPrefs.getString("endpoint_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1",
                "STRING",
                "PROVIDER"
            )
            upsertIfPresent(
                "openai_model_name",
                openAiPrefs.getString("model_name", "gpt-4o-mini") ?: "gpt-4o-mini",
                "STRING",
                "PROVIDER"
            )

            val permPrefs = appCtx.getSharedPreferences("mouse_permission_gate", Context.MODE_PRIVATE)
            upsertIfPresent(
                "internet_master_enabled",
                permPrefs.getBoolean("internet_master_enabled", false).toString(),
                "BOOLEAN",
                "SECURITY"
            )
            upsertIfPresent(
                "sub_online_ai",
                permPrefs.getBoolean("sub_online_ai", false).toString(),
                "BOOLEAN",
                "SECURITY"
            )
            upsertIfPresent(
                "sub_web_search",
                permPrefs.getBoolean("sub_web_search", false).toString(),
                "BOOLEAN",
                "SECURITY"
            )
            upsertIfPresent(
                "sub_research",
                permPrefs.getBoolean("sub_research", false).toString(),
                "BOOLEAN",
                "SECURITY"
            )

            val autonomyPrefs = appCtx.getSharedPreferences("mouse_autonomy", Context.MODE_PRIVATE)
            upsertIfPresent(
                "operating_mode",
                autonomyPrefs.getString("operating_mode", "INTELLIGENT") ?: "INTELLIGENT",
                "STRING",
                "SECURITY"
            )
        }

        private class DatabaseCallback : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                INSTANCE?.let { database ->
                    pendingSeedJob = CoroutineScope(Dispatchers.IO).launch {
                        try {
                            seedInitialData(database)
                        } catch (t: Throwable) {
                            Log.e("AppDatabase", "Initial database seed failed: ${t.message}", t)
                        }
                    }
                }
            }
        }

        private fun seedDefaultModelProfilesSql(db: SupportSQLiteDatabase, now: Long) {
            db.execSQL(
                """
                INSERT OR IGNORE INTO `model_profiles`
                (`id`, `displayName`, `providerType`, `family`, `architecture`, `parameterCount`, `quantization`, `supportsText`, `supportsVision`, `supportsAudio`, `supportsTools`, `contextWindow`, `minRamMb`, `fileSizeBytes`, `localRelativePath`, `downloadUrl`, `expectedSha256`, `runtimeStatus`, `isPreferred`, `updatedAt`)
                VALUES
                ('smollm2_360m', 'SmolLM2 360M Instruct', 'LOCAL_GGUF', 'SmolLM2', 'Llama', '360M', 'Q4_K_M', 1, 0, 0, 0, 2048, 850, 270590880, 'models/smollm2_360m.gguf', 'https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct-Q4_K_M.gguf', '2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2', 'NOT_DOWNLOADED', 0, $now),
                ('llama32_1b', 'Llama 3.2 1B Instruct', 'LOCAL_GGUF', 'Llama 3.2', 'Llama', '1.23B', 'Q4_K_M', 1, 0, 0, 0, 2048, 1600, 807694464, 'models/llama32_1b.gguf', 'https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf', '6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83', 'NOT_DOWNLOADED', 0, $now),
                ('gemma3_1b', 'Gemma 3 1B IT', 'LOCAL_GGUF', 'Gemma 3', 'Gemma 3', '1B', 'Q4_K_M', 1, 0, 0, 0, 2048, 1600, 806058240, 'models/gemma3_1b.gguf', 'https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf', '8ccc5cd1f1b3602548715ae25a66ed73fd5dc68a210412eea643eb20eb75a135', 'NOT_DOWNLOADED', 0, $now)
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR IGNORE INTO `model_profiles`
                (`id`, `displayName`, `providerType`, `family`, `architecture`, `parameterCount`, `quantization`, `supportsText`, `supportsVision`, `supportsAudio`, `supportsTools`, `contextWindow`, `minRamMb`, `fileSizeBytes`, `runtimeStatus`, `endpointUrl`, `modelIdentifier`, `credentialKeyId`, `isPreferred`, `updatedAt`)
                VALUES
                ('gemini', 'Google Gemini 1.5 Flash', 'GEMINI', 'Gemini', 'Cloud', 'Cloud', 'Online', 1, 1, 0, 1, 1000000, 0, 0, 'CONFIGURED', 'https://generativelanguage.googleapis.com', 'gemini-1.5-flash', 'gemini', 0, $now),
                ('openai_compatible', 'OpenAI-Compatible Endpoint', 'OPENAI_COMPATIBLE', 'OpenAI-Compatible', 'HTTP-API', 'Configurable', 'Online/LAN', 1, 0, 0, 1, 128000, 0, 0, 'CONFIGURED', 'https://api.openai.com/v1', 'gpt-4o-mini', 'openai_compatible', 0, $now)
                """.trimIndent()
            )
        }

        private suspend fun seedInitialData(database: AppDatabase) {
            val convId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()

            database.conversationDao().insertConversation(
                ConversationEntity(
                    id = convId,
                    title = "System Genesis & Welcome",
                    createdAt = now,
                    updatedAt = now,
                    activeMode = "SEARCH"
                )
            )

            database.messageDao().insertMessage(
                MessageEntity(
                    conversationId = convId,
                    role = "assistant",
                    content = "Greetings. I am ATLAS (Autonomous Thinking, Learning and Adaptive System) — your self-contained, on-device AI assistant.\n\n" +
                            "All reasoning runs locally using ATLAS Core AI, your Personal Memory Vault, and your Local Knowledge Base with zero external AI dependencies. " +
                            "You can inspect or manage the built-in neural runtime anytime in Settings → ATLAS Core.\n\n" +
                            "How may I assist you today?",
                    providerUsed = "ATLAS Core AI",
                    isOnline = false,
                    timestamp = now,
                    sourcesJson = "[\"Core Operating Directive 1.0\"]",
                    confidence = 1.0f,
                    operatingMode = "SEARCH"
                )
            )

            val initialMemories = listOf(
                MemoryEntity(
                    category = "PERSONAL_FACT",
                    key = "assistant_identity",
                    content = "ATLAS: Autonomous Thinking, Learning and Adaptive System. Single continuous identity, honest, self-contained, owner-aligned.",
                    importance = 5,
                    sourceMode = "SEARCH"
                ),
                MemoryEntity(
                    category = "PREFERENCE",
                    key = "default_network_policy",
                    content = "Internet access must remain OFF by default until explicitly enabled by owner for tool connections.",
                    importance = 5,
                    sourceMode = "SEARCH"
                ),
                MemoryEntity(
                    category = "PREFERENCE",
                    key = "response_tone",
                    content = "Clear, analytical, concise, and truthful. Never fabricate sources or hallucinate network activity.",
                    importance = 4,
                    sourceMode = "SEARCH"
                )
            )
            for (mem in initialMemories) {
                database.memoryDao().insertMemory(mem)
            }

            val initialKnowledge = listOf(
                KnowledgeEntity(
                    title = "Self-Contained Intelligence Architecture",
                    category = "TECHNICAL",
                    content = "ATLAS intelligence operates locally across three layers: FTS4 memory & knowledge retrieval, on-device SmolLM2 360M Q4_K_M GGUF neural inference via libjllama.so, and deterministic local fallback.",
                    tags = "architecture,offline,ai",
                    isVerified = true,
                    updatedAt = now
                ),
                KnowledgeEntity(
                    title = "Android Keystore Security",
                    category = "SECURITY",
                    content = "Sensitive credentials for user-configured connections are encrypted using AES-256-GCM hardware-backed keys inside AndroidKeyStore. Keys are never printed in plain text or logged.",
                    tags = "security,keystore,encryption",
                    isVerified = true,
                    updatedAt = now
                ),
                KnowledgeEntity(
                    title = "Honesty & Non-Hallucination Directive",
                    category = "CORE_PRINCIPLES",
                    content = "ATLAS must never claim a web search occurred when it did not, never claim an offline answer came from an online model, and never pretend a failed task was completed.",
                    tags = "honesty,ethics,rules",
                    isVerified = true,
                    updatedAt = now
                )
            )
            for (k in initialKnowledge) {
                database.knowledgeDao().insertKnowledge(k)
            }

            val defaultModels = listOf(
                ModelProfileEntity(
                    id = "smollm2_360m",
                    displayName = "SmolLM2 360M Instruct (ATLAS Core)",
                    providerType = "LOCAL_GGUF",
                    family = "SmolLM2",
                    architecture = "Llama",
                    parameterCount = "360M",
                    quantization = "Q4_K_M",
                    supportsText = true,
                    supportsVision = false,
                    supportsAudio = false,
                    supportsTools = false,
                    contextWindow = 2048,
                    minRamMb = 850L,
                    fileSizeBytes = 270_590_880L,
                    localRelativePath = "models/smollm2_360m.gguf",
                    downloadUrl = null,
                    expectedSha256 = "2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2",
                    runtimeStatus = "BUNDLED_ASSET",
                    isPreferred = true,
                    updatedAt = now
                )
            )
            for (model in defaultModels) {
                database.modelProfileDao().insertIgnore(model)
            }

            database.securityDao().insertAuditLog(
                SecurityAuditEntity(
                    timestamp = now,
                    action = "INITIAL_SYSTEM_BOOT",
                    operatingMode = "CONTROLLED",
                    status = "AUTHORIZED",
                    details = "ATLAS OS Hybrid v2 database initialized. Internet permission initialized to OFF.",
                    category = "SECURITY"
                )
            )
        }
    }
}
