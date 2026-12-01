package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entities.DeviceRegistryEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ToolConnectionEntity
import com.example.data.local.entities.ToolExecutionLogEntity
import com.example.data.repository.AtlasDataContainer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AppDatabase.closeAndResetInstance()
    }

    @After
    fun tearDown() {
        AppDatabase.closeAndResetInstance()
    }

    private fun createActualV1DatabaseFile(dbFile: File): Map<String, Int> {
        if (dbFile.exists()) dbFile.delete()
        dbFile.parentFile?.mkdirs()

        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawDb.use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `conversations` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `messages` (`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `providerUsed` TEXT NOT NULL, `isOnline` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `sourcesJson` TEXT NOT NULL, `confidence` REAL NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `memories` (`id` TEXT NOT NULL, `category` TEXT NOT NULL, `key` TEXT NOT NULL, `content` TEXT NOT NULL, `importance` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `knowledge_base` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `category` TEXT NOT NULL, `content` TEXT NOT NULL, `tags` TEXT NOT NULL, `isVerified` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `research_records` (`id` TEXT NOT NULL, `question` TEXT NOT NULL, `answer` TEXT NOT NULL, `sourcesJson` TEXT NOT NULL, `publisher` TEXT NOT NULL, `researchTimestamp` INTEGER NOT NULL, `verificationTimestamp` INTEGER, `confidence` REAL NOT NULL, `verificationStatus` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `security_audit_logs` (`id` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `action` TEXT NOT NULL, `operatingMode` TEXT NOT NULL, `status` TEXT NOT NULL, `details` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES(42, 'legacy_v1_hash')")

            // Insert 2 conversations
            db.execSQL("INSERT INTO conversations VALUES('conv-1', 'Legacy Session 1', 1000, 2000)")
            db.execSQL("INSERT INTO conversations VALUES('conv-2', 'Legacy Session 2', 3000, 4000)")

            // Insert 4 messages (3 linked to conv-1/conv-2, 1 orphaned from legacy backup import)
            db.execSQL("INSERT INTO messages VALUES('msg-1', 'conv-1', 'user', 'Hello MOUSE', 'ATLAS Local Core', 0, 1100, '[]', 1.0)")
            db.execSQL("INSERT INTO messages VALUES('msg-2', 'conv-1', 'assistant', 'Greetings owner', 'ATLAS Local Core', 0, 1200, '[\"Core\"]', 0.98)")
            db.execSQL("INSERT INTO messages VALUES('msg-3', 'conv-2', 'user', 'Check privacy', 'Gemini 1.5 Flash', 1, 3100, '[]', 0.95)")
            db.execSQL("INSERT INTO messages VALUES('msg-orphan', 'conv-orphan-99', 'assistant', 'Recovered archived message', 'MOUSE Local Core', 0, 5000, '[]', 0.9)")

            // Insert 3 memories
            db.execSQL("INSERT INTO memories VALUES('mem-1', 'PERSONAL_FACT', 'owner_name', 'Hariprasad', 5, 1000, 1000)")
            db.execSQL("INSERT INTO memories VALUES('mem-2', 'PREFERENCE', 'theme_pref', 'Dark cyan terminal', 4, 1500, 1500)")
            db.execSQL("INSERT INTO memories VALUES('mem-3', 'PROJECT', 'atlas_goal', 'Unified offline-first AI ecosystem', 5, 2000, 2500)")

            // Insert 2 knowledge cards
            db.execSQL("INSERT INTO knowledge_base VALUES('kn-1', 'Offline Rules', 'SECURITY', 'Internet off by default', 'security,offline', 1, 1000)")
            db.execSQL("INSERT INTO knowledge_base VALUES('kn-2', 'GGUF Guide', 'TECHNICAL', 'SmolLM2 360M Q4_K_M fits lightweight RAM', 'gguf,llama', 1, 2000)")

            // Insert 2 research records
            db.execSQL("INSERT INTO research_records VALUES('res-1', 'Why is the sky blue?', 'Rayleigh scattering of shorter wavelengths', '[\"Local Archive\"]', 'ATLAS Local Archive', 2200, 2200, 0.95, 'VERIFIED')")
            db.execSQL("INSERT INTO research_records VALUES('res-2', 'Android Keystore AES', 'AES-256-GCM hardware-backed keys', '[\"Android Docs\"]', 'ATLAS Research Engine', 3200, NULL, 0.90, 'UNVERIFIED')")

            // Insert 2 security audit logs
            db.execSQL("INSERT INTO security_audit_logs VALUES('aud-1', 1000, 'INITIAL_SYSTEM_BOOT', 'CONTROLLED', 'AUTHORIZED', 'Boot v1')")
            db.execSQL("INSERT INTO security_audit_logs VALUES('aud-2', 2000, 'LAUNCH_SETTINGS', 'INTELLIGENT', 'CONFIRMED_BY_USER', 'Opened settings')")

            db.version = 1
        }

        return mapOf(
            "conversations" to 2,
            "messages" to 4,
            "memories" to 3,
            "knowledge_base" to 2,
            "research_records" to 2,
            "security_audit_logs" to 2
        )
    }

    @Test
    fun `migration 1 to 2 preserves all v1 records, repairs orphans, builds fts, and validates schema`() = runBlocking {
        // 1. Create an actual v1 database and copy it before migrating
        val originalV1File = context.getDatabasePath("mouse_os_db_v1_backup")
        val beforeCounts = createActualV1DatabaseFile(originalV1File)

        val migratedDbName = "mouse_os_db_migrated_test"
        val targetFile = context.getDatabasePath(migratedDbName)
        if (targetFile.exists()) targetFile.delete()
        originalV1File.copyTo(targetFile, overwrite = true)

        // Populate legacy SharedPreferences and secure storage marker
        context.getSharedPreferences("mouse_engine_prefs", Context.MODE_PRIVATE).edit()
            .putString("preferred_provider", "openai_compatible")
            .apply()
        context.getSharedPreferences("mouse_openai_prefs", Context.MODE_PRIVATE).edit()
            .putString("endpoint_url", "https://my-ollama.local/v1")
            .putString("model_name", "llama3.2:1b")
            .apply()
        context.getSharedPreferences("mouse_permission_gate", Context.MODE_PRIVATE).edit()
            .putBoolean("internet_master_enabled", false)
            .apply()
        context.getSharedPreferences("mouse_autonomy", Context.MODE_PRIVATE).edit()
            .putString("operating_mode", "CONTROLLED")
            .apply()
        context.getSharedPreferences("mouse_secure_storage", Context.MODE_PRIVATE).edit()
            .putString("key_gemini", "ENCRYPTED_CIPHERTEXT_BLOB_UNTOUCHED")
            .apply()

        // 2. Open copied v1 database through Room v2 with MIGRATION_1_2 (runs Room schema validation)
        val db = Room.databaseBuilder(context, AppDatabase::class.java, migratedDbName)
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            // Force open + migration execution + schema validation
            val sqliteDb = db.openHelper.writableDatabase
            assertEquals(2, sqliteDb.version)

            // Integrity check
            sqliteDb.query("PRAGMA integrity_check").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("ok", cursor.getString(0))
            }

            // 3. Verify BEFORE vs AFTER record counts
            val afterConversations = db.conversationDao().countConversations()
            val afterMessages = db.messageDao().countMessages()
            val afterMemories = db.memoryDao().countMemories()
            val afterKnowledge = db.knowledgeDao().countKnowledge()
            val afterResearch = db.researchDao().countResearch()
            val afterAudit = db.securityDao().countAuditLogs()

            // Conversations = 2 original + 1 recovered orphan conversation
            assertEquals(beforeCounts["conversations"]!! + 1, afterConversations)
            assertEquals(beforeCounts["messages"]!!, afterMessages)
            assertEquals(beforeCounts["memories"]!!, afterMemories)
            assertEquals(beforeCounts["knowledge_base"]!!, afterKnowledge)
            assertEquals(beforeCounts["research_records"]!!, afterResearch)
            // Audit logs = 2 original + 1 DB_MIGRATION_1_2 entry
            assertEquals(beforeCounts["security_audit_logs"]!! + 1, afterAudit)

            // 4. Verify exact original records and field values remained intact
            val orphanConv = db.conversationDao().getConversationById("conv-orphan-99")
            assertNotNull("Orphan message conversationId must be recovered", orphanConv)
            assertEquals("Recovered Session", orphanConv?.title)

            val conv1Msgs = db.messageDao().getMessagesList("conv-1")
            assertEquals(2, conv1Msgs.size)
            assertEquals("Hello MOUSE", conv1Msgs[0].content)
            assertEquals("SEARCH", conv1Msgs[0].operatingMode)

            val mem1 = db.memoryDao().getMemoryById("mem-1")
            assertNotNull(mem1)
            assertEquals("Hariprasad", mem1?.content)

            // 5. Verify FTS4 search finds migrated v1 memories
            val ftsResults = db.memoryDao().searchMemoriesFts("offline*")
            assertEquals(1, ftsResults.size)
            assertEquals("mem-3", ftsResults[0].id)

            // 6. Verify 7 new tables exist & baseline model profiles seeded
            val models = db.modelProfileDao().getAllModelsList()
            assertEquals(5, models.size)
            assertTrue(models.any { it.id == "smollm2_360m" })
            assertTrue(models.any { it.id == "llama32_1b" })
            assertTrue(models.any { it.id == "gemma3_1b" })

            // 7. Sync legacy non-secret preferences into app_preferences
            AppDatabase.syncLegacyPreferencesToRoom(context, db)
            assertEquals("openai_compatible", db.appPreferenceDao().getPreference("preferred_provider")?.prefValue)
            assertEquals("https://my-ollama.local/v1", db.appPreferenceDao().getPreference("openai_endpoint_url")?.prefValue)
            assertEquals("llama3.2:1b", db.appPreferenceDao().getPreference("openai_model_name")?.prefValue)
            assertEquals("false", db.appPreferenceDao().getPreference("internet_master_enabled")?.prefValue)
            assertEquals("CONTROLLED", db.appPreferenceDao().getPreference("operating_mode")?.prefValue)

            // Confirm mouse_secure_storage was never exposed or migrated as plaintext
            assertNull(db.appPreferenceDao().getPreference("key_gemini"))
            assertEquals(
                "ENCRYPTED_CIPHERTEXT_BLOB_UNTOUCHED",
                context.getSharedPreferences("mouse_secure_storage", Context.MODE_PRIVATE).getString("key_gemini", null)
            )
        } finally {
            db.close()
            targetFile.delete()
            originalV1File.delete()
        }
    }

    @Test
    fun `fresh v2 installation passes integrity check and unified repositories share data across modes`() = runBlocking {
        val freshDbName = "mouse_os_db_fresh_v2_test"
        val freshFile = context.getDatabasePath(freshDbName)
        if (freshFile.exists()) freshFile.delete()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, freshDbName)
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            val container = AtlasDataContainer(context, db)

            // Verify integrity on fresh v2 database
            db.openHelper.writableDatabase.query("PRAGMA integrity_check").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("ok", cursor.getString(0))
            }

            // Shared Search + Connection + Full Access unified repository test
            val mem = MemoryEntity(
                category = "PROJECT",
                key = "unified_core",
                content = "Single ATLAS core across Search, Connection, and Full Access",
                sourceMode = "SEARCH"
            )
            container.knowledge.saveMemory(mem)
            val searched = container.knowledge.searchMemoriesSmart("unified")
            assertTrue(searched.any { it.id == mem.id })

            // Connection + Tool Execution Log FK check
            val conn = ToolConnectionEntity(
                id = "conn-mcp-1",
                name = "Local MCP Files",
                connectionType = "MCP_HTTP",
                baseUrlOrTarget = "http://127.0.0.1:8080/mcp",
                authType = "BEARER_KEYSTORE",
                credentialKeyId = "mcp_local_token"
            )
            container.connections.upsertConnection(conn)

            val log = ToolExecutionLogEntity(
                id = "log-1",
                connectionId = conn.id,
                toolName = "list_dir",
                operatingMode = "CONNECTION",
                requestSummary = "path=/docs",
                status = "SUCCESS"
            )
            container.connections.logExecution(log)

            // Deleting connection sets log.connectionId = NULL (ON DELETE SET NULL) without losing audit log
            container.connections.deleteConnection(conn.id)
            val recentLogs = db.toolExecutionLogDao().getRecentLogs(10)
            assertEquals(1, recentLogs.size)
            assertNull(recentLogs[0].connectionId)

            // Attachment binary storage + integrity check + missing detection
            val bytes = "ATLAS_SAMPLE_IMAGE_BYTES".toByteArray()
            val att = container.conversations.attachFile(
                input = ByteArrayInputStream(bytes),
                fileName = "screen_capture.png",
                mimeType = "image/png",
                mediaCategory = "SCREENSHOT",
                ownerType = "FULL_ACCESS_CAPTURE",
                ownerId = "task-1"
            )
            assertTrue(container.attachmentStore.verifyIntegrity(att))
            assertFalse(att.isMissing)

            // Simulate missing attachment file after external deletion
            container.attachmentStore.deleteFile(att)
            val verifiedList = container.conversations.verifyAttachments()
            assertTrue(verifiedList.first { it.id == att.id }.isMissing)

            // Device registry + shared conversation message
            container.devices.upsertDevice(
                DeviceRegistryEntity(
                    id = "desktop-1",
                    deviceName = "Owner Linux Workstation",
                    platform = "LINUX",
                    role = "INFERENCE_HOST",
                    trustStatus = "TRUSTED"
                )
            )
            assertEquals(1, container.devices.getAllDevices().size)

            container.conversations.appendMessage(
                MessageEntity(
                    conversationId = "shared-conv-1",
                    role = "assistant",
                    content = "Executed across unified layer",
                    operatingMode = "FULL_ACCESS"
                ),
                mode = "FULL_ACCESS"
            )
            assertEquals(1, db.messageDao().getMessagesList("shared-conv-1").size)
        } finally {
            db.close()
            freshFile.delete()
        }
    }
}
