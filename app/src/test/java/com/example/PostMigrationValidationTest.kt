package com.example

import android.content.Context
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.MouseEngine
import com.example.ai.runtime.LocalGgufRuntime
import com.example.ai.runtime.LocalModelManager
import com.example.ai.runtime.ManagedModel
import com.example.ai.runtime.ModelRuntimeStatus
import com.example.data.local.AppDatabase
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.MessageEntity
import com.example.data.local.entities.ResearchEntity
import com.example.security.KeystoreManager
import com.example.security.NetworkAuditTracker
import com.example.security.PermissionGate
import com.example.service.BackupRestoreService
import com.example.ui.InteractionMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PostMigrationValidationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetPermissionGateSingleton()
        NetworkAuditTracker.clear()
        PermissionGate.getInstance(context).setMasterInternetPermission(false)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        PermissionGate.getInstance(context).setMasterInternetPermission(false)
        resetPermissionGateSingleton()
        LocalModelManager(context).getBuiltInModelFile().delete()
        ShadowStatFs.reset()
    }

    private fun resetPermissionGateSingleton() {
        val field = PermissionGate::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        field.set(null, null)
    }

    @Test
    fun `bundled smollm2 asset provisions atomically, verifies sha256, parses gguf header, and reuses file`() = runBlocking {
        // Provide sufficient simulated disk stats for Robolectric host environment
        ShadowStatFs.registerStats(Environment.getDataDirectory(), 4096, 200_000, 200_000)

        val manager = LocalModelManager(context)
        assertTrue("Bundled GGUF asset must exist in APK assets", manager.assetExists())

        val extracted = manager.ensureModelProvisioned(verifyHash = true)
        assertNotNull("Provisioned GGUF file must exist", extracted)
        assertEquals(ManagedModel.BUILTIN_MODEL_SIZE_BYTES, extracted!!.length())

        val stateAfterProvision = manager.builtInModelState.value
        assertEquals(ModelRuntimeStatus.READY_STANDBY, stateAfterProvision.status)
        assertEquals(true, stateAfterProvision.isChecksumVerified)
        assertEquals(ManagedModel.BUILTIN_EXPECTED_SHA256, stateAfterProvision.actualSha256)
        assertNotNull("GGUF format version should parse cleanly", stateAfterProvision.ggufVersion)
        assertTrue((stateAfterProvision.tensorCount ?: 0L) > 0L)

        // Second call should reuse existing extracted file idempotently
        val reused = manager.ensureModelProvisioned(verifyHash = false)
        assertEquals(extracted.absolutePath, reused?.absolutePath)
        assertEquals(ManagedModel.BUILTIN_MODEL_SIZE_BYTES, reused?.length())
    }

    @Test
    fun `permission gate blocks unauthorized network calls, audits events, and local ai triggers zero network events`() = runBlocking {
        val gate = PermissionGate.getInstance(context)
        gate.setMasterInternetPermission(false)
        val start = System.currentTimeMillis()

        // Local AI requests across all 3 modes even when internet permission is toggled ON
        gate.setMasterInternetPermission(true)
        db.conversationDao().insertConversation(ConversationEntity(id = "net-audit-conv", title = "Audit"))
        val engine = MouseEngine(context, db, gate, KeystoreManager(context))
        engine.processUserMessage("net-audit-conv", "Who are you?", InteractionMode.SEARCH)
        engine.processUserMessage("net-audit-conv", "Check configured tools", InteractionMode.CONNECTION)
        engine.processUserMessage("net-audit-conv", "Check device readiness", InteractionMode.FULL_ACCESS)
        assertEquals(
            "Local AI requests must trigger zero network calls",
            0,
            NetworkAuditTracker.getEventsSince(start).size
        )

        // Denied when master switch is OFF
        gate.setMasterInternetPermission(false)
        var securityThrown = false
        try {
            gate.assertNetworkAllowed("ConnectionsTest", "https://external.example.com/mcp")
        } catch (_: SecurityException) {
            securityThrown = true
        }
        assertTrue("PermissionGate must throw SecurityException when disabled", securityThrown)
        assertEquals(1, NetworkAuditTracker.getBlockedRequestsCountSince(start))

        // Allowed and audited when enabled
        gate.setMasterInternetPermission(true)
        gate.setSubPermission(onlineAi = false, webSearch = true, research = false)
        assertFalse(gate.state.value.allowOnlineAi)
        assertTrue(gate.state.value.allowWebSearch)
        assertFalse(gate.state.value.allowResearchAggregation)
        val prefs = context.getSharedPreferences("mouse_permission_gate", Context.MODE_PRIVATE)
        assertTrue(prefs.getBoolean("internet_master_enabled", false))
        assertFalse(prefs.getBoolean("sub_online_ai", true))
        assertTrue(prefs.getBoolean("sub_web_search", false))
        assertFalse(prefs.getBoolean("sub_research", true))

        // Simulate app restart and confirm PermissionGate restores persisted preferences
        resetPermissionGateSingleton()
        val reloadedGate = PermissionGate.getInstance(context)
        assertTrue(reloadedGate.state.value.isInternetEnabled)
        assertFalse(reloadedGate.state.value.allowOnlineAi)
        assertTrue(reloadedGate.state.value.allowWebSearch)
        assertFalse(reloadedGate.state.value.allowResearchAggregation)

        reloadedGate.assertNetworkAllowed("ConnectionsTest", "https://external.example.com/mcp")
        assertEquals(1, NetworkAuditTracker.getOutgoingRequestsCountSince(start))
    }

    @Test
    fun `backup restore service exports atlas archive, supports legacy mouse archive, and excludes secrets`() = runBlocking {
        db.conversationDao().insertConversation(ConversationEntity(id = "c1", title = "Backup Conv"))
        db.messageDao().insertMessage(
            MessageEntity(id = "m1", conversationId = "c1", role = "user", content = "Saved note", timestamp = 1000L)
        )
        db.memoryDao().insertMemory(
            MemoryEntity(id = "mem-1", category = "PREFERENCE", key = "tone", content = "Concise", importance = 4)
        )
        db.knowledgeDao().insertKnowledge(
            KnowledgeEntity(id = "kn-1", title = "Policy", category = "SECURITY", content = "Local first")
        )
        db.researchDao().insertResearch(
            ResearchEntity(
                id = "res-1",
                question = "Architecture?",
                answer = "Self-contained Core",
                sourcesJson = "[\"ATLAS Local Archive\"]",
                publisher = "ATLAS Local Archive",
                confidence = 0.95f
            )
        )

        val backupService = BackupRestoreService(db)
        val exportedJson = backupService.createBackupJson()
        assertTrue(exportedJson.contains("ATLAS_BACKUP_ARCHIVE"))
        assertFalse(exportedJson.contains("MOUSE_ENCRYPTION_KEY"))
        assertFalse(exportedJson.contains("mouse_secure_storage"))

        val meta = backupService.inspectBackup(exportedJson)
        assertNotNull(meta)
        assertEquals(1, meta!!.messageCount)
        assertEquals(1, meta.memoryCount)
        assertEquals(1, meta.knowledgeCount)
        assertEquals(1, meta.researchCount)

        // Restore into cleared DB and verify counts intact
        val restored = backupService.restoreFromJson(exportedJson, clearExisting = true)
        assertTrue(restored)
        assertEquals(1, db.messageDao().countMessages())
        assertEquals(1, db.memoryDao().countMemories())
        assertEquals(1, db.knowledgeDao().countKnowledge())
        assertEquals(1, db.researchDao().countResearch())

        // Legacy MOUSE_BACKUP_ARCHIVE compatibility check
        val legacyJson = exportedJson.replace("ATLAS_BACKUP_ARCHIVE", "MOUSE_BACKUP_ARCHIVE")
        assertNotNull(backupService.inspectBackup(legacyJson))
        assertTrue(backupService.restoreFromJson(legacyJson, clearExisting = true))
    }

    @Test
    fun `native gguf runtime gracefully checks abi and state transitions when unloaded`() {
        val runtime = LocalGgufRuntime.getInstance()
        runtime.unloadModel()
        assertFalse(runtime.isModelLoaded)
        assertFalse(runtime.isActivelyGenerating)
    }
}
