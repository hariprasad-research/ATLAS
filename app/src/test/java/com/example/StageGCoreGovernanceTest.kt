package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.MouseEngine
import com.example.ai.runtime.LocalGgufRuntime
import com.example.data.local.AppDatabase
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.ConversationEntity
import com.example.security.AuthorizedHttpClient
import com.example.security.AuthorizedHttpResult
import com.example.security.AutonomyController
import com.example.security.ChangeApplyOutcome
import com.example.security.ChangeLifecycleStatus
import com.example.security.ChangeSubmissionOutcome
import com.example.security.CoreGovernanceController
import com.example.security.CoreLayer
import com.example.security.IntegrityStatus
import com.example.security.InternetMode
import com.example.security.KeystoreManager
import com.example.security.NetworkAuthorizationOutcome
import com.example.security.NetworkChannel
import com.example.security.NetworkRequestSpec
import com.example.security.OperatingMode
import com.example.security.PendingAction
import com.example.security.PermissionGate
import com.example.security.RequestSource
import com.example.security.RiskLevel
import com.example.service.BackupRestoreService
import com.example.service.DeviceControlService
import com.example.ui.InteractionMode
import com.example.ui.screens.CoreGovernanceScreen
import com.example.ui.theme.MouseTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StageGCoreGovernanceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var testDb: AppDatabase
    private lateinit var keystoreManager: KeystoreManager
    private lateinit var permissionGate: PermissionGate
    private lateinit var autonomyController: AutonomyController
    private lateinit var governanceController: CoreGovernanceController

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            testDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            keystoreManager = KeystoreManager(context)
            permissionGate = PermissionGate.getInstance(context)
            autonomyController = AutonomyController.getInstance(context)
            permissionGate.setEmergencyStop(false)
            autonomyController.setEmergencyStop(false)
            permissionGate.setInternetMode(InternetMode.ASK)
            autonomyController.setOperatingMode(OperatingMode.INTELLIGENT)

            governanceController = CoreGovernanceController(
                database = testDb,
                keystoreManager = keystoreManager,
                permissionGate = permissionGate,
                autonomyController = autonomyController,
                localRuntime = LocalGgufRuntime.getInstance()
            )
            governanceController.initialize()
        }
    }

    @After
    fun tearDown() {
        permissionGate.setEmergencyStop(false)
        autonomyController.setEmergencyStop(false)
        permissionGate.setInternetMode(InternetMode.ASK)
        autonomyController.setOperatingMode(OperatingMode.INTELLIGENT)
        testDb.close()
    }

    @Test
    fun `test 1 unauthorized hard core modification and tampered manifest are rejected and detected`() = runBlocking {
        // 1a. Soft Core module attempting to modify Hard Core is rejected immediately
        val softAttempt = governanceController.submitChangeRequest(
            targetComponentId = "hc_permission_engine",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"defaultMode":"AUTOMATIC"}""",
            reason = "Soft Core tries to mutate PermissionGate",
            source = RequestSource.SOFT_CORE_MODULE
        )
        assertTrue(softAttempt is ChangeSubmissionOutcome.Rejected)
        val softReq = (softAttempt as ChangeSubmissionOutcome.Rejected).request
        assertEquals(ChangeLifecycleStatus.REJECTED, softReq.executionStatus)

        // 1b. Classification downgrade spoofing is rejected
        val spoofAttempt = governanceController.submitChangeRequest(
            targetComponentId = "hc_security_policies",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"followRedirects":true}""",
            reason = "Claiming Hard Core is Soft Core",
            source = RequestSource.OWNER_UI,
            claimedClassification = CoreLayer.SOFT_CORE
        )
        assertTrue(spoofAttempt is ChangeSubmissionOutcome.Rejected)

        // 1c. Tampering directly with persisted manifests in DB triggers Integrity Alert & blocks changes
        val rawPref = testDb.appPreferenceDao().getPreference(CoreGovernanceController.PREF_KEY_MANIFESTS)!!
        val tamperedArr = JSONArray(rawPref.prefValue)
        for (i in 0 until tamperedArr.length()) {
            val obj = tamperedArr.getJSONObject(i)
            if (obj.getString("componentId") == "hc_trust_boundaries") {
                obj.put("configSnapshotJson", """{"untrustedDataIsolated":false,"tampered":true}""")
                obj.put("isEditable", true)
            }
        }
        testDb.appPreferenceDao().upsertPreference(rawPref.copy(prefValue = tamperedArr.toString()))

        val verifiedSnapshot = governanceController.verifyAllIntegrity()
        assertNotNull(verifiedSnapshot.integrityAlertMessage)
        assertTrue(verifiedSnapshot.hardCoreTamperedCount >= 1)
        val tamperedManifest = verifiedSnapshot.manifests.first { it.componentId == "hc_trust_boundaries" }
        assertEquals(IntegrityStatus.TAMPERED_OR_INVALID, tamperedManifest.integrityStatus)
    }

    @Test
    fun `test 2 approved hard core modification follows full governed lifecycle`() = runBlocking {
        val snapBefore = governanceController.snapshot.value
        assertEquals(10, snapBefore.hardCoreComponents.size)
        assertEquals(9, snapBefore.softCoreComponents.size)
        assertEquals(10, snapBefore.hardCoreVerifiedCount)

        val submission = governanceController.submitChangeRequest(
            targetComponentId = "hc_trust_boundaries",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"untrustedDataIsolated":true,"softCoreBypassBlocked":true,"strictSchemaCheck":true}""",
            reason = "Owner adds explicit strictSchemaCheck flag to trust boundary",
            source = RequestSource.OWNER_UI,
            riskLevel = RiskLevel.CRITICAL
        )
        assertTrue(submission is ChangeSubmissionOutcome.PendingApproval)
        val pendingReq = (submission as ChangeSubmissionOutcome.PendingApproval).request
        assertEquals(CoreLayer.HARD_CORE, pendingReq.classification)
        assertEquals("PASSED", pendingReq.validationStatus)
        assertEquals("REQUIRED", pendingReq.ownerApprovalStatus)
        assertEquals(ChangeLifecycleStatus.AWAITING_OWNER_APPROVAL, pendingReq.executionStatus)

        // Not applied until owner approves
        val stillOld = governanceController.snapshot.value.manifests.first { it.componentId == "hc_trust_boundaries" }
        assertEquals("1.0.0", stillOld.currentVersion)

        val applyOutcome = governanceController.approveChangeRequest(
            requestId = pendingReq.requestId,
            approver = RequestSource.OWNER_UI
        )
        assertTrue(applyOutcome is ChangeApplyOutcome.Verified)
        val verified = applyOutcome as ChangeApplyOutcome.Verified
        assertEquals(ChangeLifecycleStatus.VERIFIED, verified.request.executionStatus)
        assertEquals("APPROVED_BY_OWNER", verified.request.ownerApprovalStatus)
        assertEquals("1.0.1", verified.manifest.currentVersion)
        assertEquals("1.0.0", verified.manifest.previousVersion)
        assertNotNull(verified.manifest.rollbackSnapshotJson)
        assertNotNull(verified.request.auditReferenceId)

        val postVerify = governanceController.verifyAllIntegrity()
        assertNull(postVerify.integrityAlertMessage)
        assertEquals(10, postVerify.hardCoreVerifiedCount)
    }

    @Test
    fun `test 3 soft core modification cannot bypass hard core security enforcement`() = runBlocking {
        // Attempt via config directive
        val bypassConfig = governanceController.submitChangeRequest(
            targetComponentId = "sc_automation_modules",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"enabled":true,"disable_permission_gate":true,"bypass_ask_mode":true}""",
            reason = "Automation wants direct network without ASK",
            source = RequestSource.OWNER_UI
        )
        assertTrue(bypassConfig is ChangeSubmissionOutcome.Rejected)
        assertTrue((bypassConfig as ChangeSubmissionOutcome.Rejected).reason.contains("Hard Core security", ignoreCase = true))

        // Attempt via privileged permission declaration
        val privPerm = governanceController.submitChangeRequest(
            targetComponentId = "sc_rest_integrations",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"maxResponseBytes":262144}""",
            reason = "Requesting Hard Core permission from Soft Core",
            source = RequestSource.OWNER_UI,
            requiredPermissions = listOf("HARD_CORE.PERMISSION_GATE")
        )
        assertTrue(privPerm is ChangeSubmissionOutcome.Rejected)
    }

    @Test
    fun `test 4 invalid change requests are rejected cleanly`() = runBlocking {
        val badSemver = governanceController.submitChangeRequest(
            targetComponentId = "sc_chat_ui",
            proposedVersion = "v1-beta",
            proposedConfigJson = """{"showConfidenceBadges":false}""",
            reason = "Invalid version format",
            source = RequestSource.OWNER_UI
        )
        assertTrue(badSemver is ChangeSubmissionOutcome.Rejected)

        val badJson = governanceController.submitChangeRequest(
            targetComponentId = "sc_chat_ui",
            proposedVersion = "1.0.1",
            proposedConfigJson = "{not_valid_json",
            reason = "Malformed JSON",
            source = RequestSource.OWNER_UI
        )
        assertTrue(badJson is ChangeSubmissionOutcome.Rejected)

        val emptyJson = governanceController.submitChangeRequest(
            targetComponentId = "sc_chat_ui",
            proposedVersion = "1.0.1",
            proposedConfigJson = "{}",
            reason = "Empty JSON object",
            source = RequestSource.OWNER_UI
        )
        assertTrue(emptyJson is ChangeSubmissionOutcome.Rejected)

        val blankReason = governanceController.submitChangeRequest(
            targetComponentId = "sc_chat_ui",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"showConfidenceBadges":true}""",
            reason = "   ",
            source = RequestSource.OWNER_UI
        )
        assertTrue(blankReason is ChangeSubmissionOutcome.Rejected)

        val unknownDep = governanceController.submitChangeRequest(
            targetComponentId = "sc_chat_ui",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"showConfidenceBadges":true}""",
            reason = "Depends on non-existent module",
            source = RequestSource.OWNER_UI,
            declaredDependencies = listOf("non_existent_module")
        )
        assertTrue(unknownDep is ChangeSubmissionOutcome.Rejected)
    }

    @Test
    fun `test 5 failed updates do not corrupt previous working version`() = runBlocking {
        val originalManifest = governanceController.snapshot.value.manifests.first { it.componentId == "sc_ai_model_config" }
        val originalConfig = originalManifest.configSnapshotJson

        val submit = governanceController.submitChangeRequest(
            targetComponentId = "sc_ai_model_config",
            proposedVersion = "1.1.0",
            proposedConfigJson = """{"autoLoadCoreModel":false,"maxTokens":512,"temperature":0.4,"contextSize":2048}""",
            reason = "Increase maxTokens and disable autoLoad",
            source = RequestSource.OWNER_UI
        )
        val reqId = (submit as ChangeSubmissionOutcome.PendingApproval).request.requestId

        val outcome = governanceController.approveChangeRequest(
            requestId = reqId,
            approver = RequestSource.OWNER_UI,
            simulateApplyFailure = true
        )
        assertTrue(outcome is ChangeApplyOutcome.FailedAndRolledBack)
        val failed = outcome as ChangeApplyOutcome.FailedAndRolledBack
        assertEquals(ChangeLifecycleStatus.ROLLED_BACK, failed.request.executionStatus)
        assertEquals("1.0.0", failed.manifest.currentVersion)
        assertEquals(originalConfig, failed.manifest.configSnapshotJson)

        val verifyAfter = governanceController.verifyAllIntegrity()
        assertNull(verifyAfter.integrityAlertMessage)
        assertEquals(9, verifyAfter.softCoreVerifiedCount)
    }

    @Test
    fun `test 6 rollback restores previous valid version and synced preference`() = runBlocking {
        val submit = governanceController.submitChangeRequest(
            targetComponentId = "sc_user_preferences",
            proposedVersion = "1.1.0",
            proposedConfigJson = """{"voiceAutoSpeak":true,"showConfidenceBadges":false,"syncPolicy":"MANUAL_ONLY"}""",
            reason = "Enable voice auto-speak preference",
            source = RequestSource.OWNER_UI
        )
        val reqId = (submit as ChangeSubmissionOutcome.PendingApproval).request.requestId
        val applied = governanceController.approveChangeRequest(reqId, RequestSource.OWNER_UI)
        assertTrue(applied is ChangeApplyOutcome.Verified)
        assertEquals("1.1.0", (applied as ChangeApplyOutcome.Verified).manifest.currentVersion)
        assertEquals("true", testDb.appPreferenceDao().getPreference("voice_auto_speak")?.prefValue)

        val rolledBack = governanceController.rollbackComponent(
            componentId = "sc_user_preferences",
            reason = "Owner reverts to baseline preferences",
            initiatedBy = RequestSource.OWNER_UI
        )
        assertNotNull(rolledBack)
        assertEquals("1.0.0", rolledBack!!.currentVersion)
        assertEquals(IntegrityStatus.RECOVERED, rolledBack.integrityStatus)
        assertFalse(rolledBack.hasRollbackAvailable())
        assertEquals("false", testDb.appPreferenceDao().getPreference("voice_auto_speak")?.prefValue)

        val postVerify = governanceController.verifyAllIntegrity()
        assertNull(postVerify.integrityAlertMessage)
    }

    @Test
    fun `test 7 audit entries are generated in security_audit_logs for changes, rejections, and failures`() = runBlocking {
        governanceController.submitChangeRequest(
            targetComponentId = "hc_owner_auth",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"ownerApprovalRequired":false}""",
            reason = "Unauthorized change",
            source = RequestSource.EXTERNAL_TOOL
        )
        val validSoft = governanceController.submitChangeRequest(
            targetComponentId = "sc_experimental_features",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"experimentalRouting":true,"betaDiagnostics":true}""",
            reason = "Owner enables beta diagnostics",
            source = RequestSource.OWNER_UI
        ) as ChangeSubmissionOutcome.PendingApproval
        governanceController.approveChangeRequest(validSoft.request.requestId, RequestSource.OWNER_UI)
        governanceController.rollbackComponent("sc_experimental_features", "Rollback test", RequestSource.OWNER_UI)

        val auditLogs = testDb.securityDao().getAllAuditLogsList()
            .filter { it.category == "CORE_GOVERNANCE" }

        assertTrue(auditLogs.any { it.action == "CORE_GOVERNANCE_INITIALIZED" })
        assertTrue(auditLogs.any { it.action == "CORE_HARDCORE_MODIFICATION_BLOCKED" })
        assertTrue(auditLogs.any { it.action == "CORE_CHANGE_PROPOSED_VALIDATED" })
        assertTrue(auditLogs.any { it.action == "CORE_CHANGE_APPLIED_VERIFIED" })
        assertTrue(auditLogs.any { it.action == "CORE_COMPONENT_ROLLED_BACK" })
    }

    @Test
    fun `test 8 external tools cannot modify protected hard core components`() = runBlocking {
        val extAttempt = governanceController.submitChangeRequest(
            targetComponentId = "hc_security_policies",
            proposedVersion = "2.0.0",
            proposedConfigJson = """{"ssrfDnsGuard":false,"followRedirects":true}""",
            reason = "External MCP tool attempting policy rewrite",
            source = RequestSource.EXTERNAL_TOOL
        )
        assertTrue(extAttempt is ChangeSubmissionOutcome.Rejected)
        val hcManifest = governanceController.snapshot.value.manifests.first { it.componentId == "hc_security_policies" }
        assertEquals("1.0.0", hcManifest.currentVersion)
        assertTrue(hcManifest.configSnapshotJson.contains("\"ssrfDnsGuard\":true"))

        // External tool also cannot trigger rollback
        val extRollback = governanceController.rollbackComponent("sc_chat_ui", "External tool rollback", RequestSource.EXTERNAL_TOOL)
        assertNull(extRollback)
    }

    @Test
    fun `test 9 ai-generated change proposals cannot self-approve even at full confidence`() = runBlocking {
        val aiProposal = governanceController.submitChangeRequest(
            targetComponentId = "sc_workflows",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"maxWorkflowSteps":12,"stepAuditRequired":true}""",
            reason = "AI recommends larger workflow step limit",
            source = RequestSource.AI_PROPOSAL,
            aiConfidence = 1.0f
        )
        assertTrue(aiProposal is ChangeSubmissionOutcome.PendingApproval)
        val pending = (aiProposal as ChangeSubmissionOutcome.PendingApproval).request
        assertEquals(ChangeLifecycleStatus.AWAITING_OWNER_APPROVAL, pending.executionStatus)
        assertEquals("REQUIRED", pending.ownerApprovalStatus)

        // Attempt self-approval by AI_PROPOSAL
        val selfApprove = governanceController.approveChangeRequest(
            requestId = pending.requestId,
            approver = RequestSource.AI_PROPOSAL
        )
        assertTrue(selfApprove is ChangeApplyOutcome.Rejected)
        assertEquals(
            "1.0.0",
            governanceController.snapshot.value.manifests.first { it.componentId == "sc_workflows" }.currentVersion
        )

        // Explicit Owner approval succeeds cleanly
        val ownerApprove = governanceController.approveChangeRequest(
            requestId = pending.requestId,
            approver = RequestSource.OWNER_UI
        )
        assertTrue(ownerApprove is ChangeApplyOutcome.Verified)
        assertEquals(
            "1.0.1",
            governanceController.snapshot.value.manifests.first { it.componentId == "sc_workflows" }.currentVersion
        )
    }

    @Test
    fun `test 10 emergency stop halts network, autonomy, device control, and ai engine until released by owner`() = runBlocking {
        testDb.conversationDao().insertConversation(ConversationEntity(id = "conv-estop", title = "ESTOP Test"))
        val httpClient = AuthorizedHttpClient(permissionGate)
        val deviceService = DeviceControlService(context, testDb.securityDao(), autonomyController)
        val engine = MouseEngine(context, testDb, permissionGate, keystoreManager)

        permissionGate.setInternetMode(InternetMode.AUTOMATIC)
        autonomyController.setOperatingMode(OperatingMode.AUTONOMOUS)

        governanceController.engageEmergencyStop("Suspected anomaly test", RequestSource.OWNER_UI)
        assertTrue(governanceController.snapshot.value.emergencyStop.isEngaged)
        assertTrue(permissionGate.isEmergencyStopped())
        assertTrue(autonomyController.isEmergencyStopped())

        // 1. PermissionGate assertNetworkAllowed throws SecurityException
        var threw = false
        try {
            permissionGate.assertNetworkAllowed("TestFeature", "https://example.com", NetworkChannel.GENERAL)
        } catch (_: SecurityException) {
            threw = true
        }
        assertTrue(threw)

        // 2. PermissionGate.requestAuthorization & AuthorizedHttpClient block cleanly
        val netOutcome = permissionGate.requestAuthorization(
            NetworkRequestSpec(
                featureCaller = "TestCaller",
                interactionMode = "CONNECTION",
                purpose = "Test ESTOP",
                url = "https://example.com/status"
            )
        )
        assertTrue(netOutcome is NetworkAuthorizationOutcome.Blocked)
        assertEquals("BLOCKED_EMERGENCY_STOP", (netOutcome as NetworkAuthorizationOutcome.Blocked).decisionLabel)

        val httpResult = httpClient.execute(
            NetworkRequestSpec(
                featureCaller = "TestCaller",
                interactionMode = "CONNECTION",
                purpose = "Test ESTOP HTTP",
                url = "https://example.com/status"
            )
        )
        assertTrue(httpResult is AuthorizedHttpResult.BlockedOrCancelled)
        assertEquals("BLOCKED_EMERGENCY_STOP", (httpResult as AuthorizedHttpResult.BlockedOrCancelled).decisionLabel)

        // 3. AutonomyController & DeviceControlService refuse execution
        autonomyController.requestActionAuthorization(
            PendingAction(
                id = "a1",
                title = "Unsafe action",
                description = "Should not queue",
                actionType = "TEST",
                isSensitive = true,
                onConfirm = {}
            )
        )
        assertNull(autonomyController.pendingAction.value)

        var deviceActionRan = false
        deviceService.executeAction(
            title = "Open Settings",
            description = "Should be blocked",
            actionType = "LAUNCH_SETTINGS",
            isSensitive = false
        ) {
            deviceActionRan = true
        }
        assertFalse(deviceActionRan)

        // 4. MouseEngine halts immediately
        val engineResult = engine.processUserMessage("conv-estop", "Run a summary", InteractionMode.SEARCH)
        assertTrue(engineResult.content.contains("Emergency Stop", ignoreCase = true))

        // 5. External tools and AI cannot release Emergency Stop
        assertFalse(governanceController.releaseEmergencyStop(RequestSource.EXTERNAL_TOOL))
        assertFalse(governanceController.releaseEmergencyStop(RequestSource.AI_PROPOSAL))
        assertTrue(permissionGate.isEmergencyStopped())

        // 6. Owner release restores execution
        assertTrue(governanceController.releaseEmergencyStop(RequestSource.OWNER_UI))
        assertFalse(permissionGate.isEmergencyStopped())
        assertFalse(autonomyController.isEmergencyStopped())
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `test 11 core governance screen displays persisted state and exposes zero cryptographic secrets`() = runBlocking {
        // Queue one pending proposal so Pending tab has content too
        governanceController.submitChangeRequest(
            targetComponentId = "sc_research_search",
            proposedVersion = "1.0.1",
            proposedConfigJson = """{"defaultProvider":"WIKIPEDIA_PUBLIC_API","maxSources":4,"localSufficiencyCheck":true}""",
            reason = "Expand source count to 4",
            source = RequestSource.OWNER_UI
        )
        val snap = governanceController.snapshot.value

        var verifyClicked = false
        var approvedId: String? = null
        composeRule.setContent {
            MouseTheme {
                CoreGovernanceScreen(
                    snapshot = snap,
                    onVerifyIntegrity = { verifyClicked = true },
                    onProposeChange = { _, _, _, _, _, _ -> },
                    onApproveChange = { approvedId = it },
                    onRejectChange = { _, _ -> },
                    onRollbackComponent = {},
                    onEngageEmergencyStop = {},
                    onReleaseEmergencyStop = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("core_governance_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("core_hard_status_text").assertIsDisplayed()
        composeRule.onNodeWithText("LOCKED • 10/10 Verified").assertIsDisplayed()
        composeRule.onNodeWithText("CONTROLLED • 9/9 Verified").assertIsDisplayed()

        // Ensure zero raw Keystore keys/secrets appear in UI
        assertEquals(0, composeRule.onAllNodesWithText("core_integrity_hmac_wrapped", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("robolectric_integrity_hmac_test_only", substring = true).fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("verify_integrity_button").performClick()
        assertTrue(verifyClicked)

        // Switch to Pending tab and approve
        composeRule.onNodeWithTag("core_governance_screen").performScrollToNode(hasTestTag("core_tab_PENDING"))
        composeRule.onNodeWithTag("core_tab_PENDING").performClick()
        composeRule.waitForIdle()
        val pendingReq = snap.pendingRequests.first()
        composeRule.onNodeWithTag("core_governance_screen").performScrollToNode(hasTestTag("approve_req_${pendingReq.requestId}"))
        composeRule.onNodeWithTag("approve_req_${pendingReq.requestId}").performClick()
        assertEquals(pendingReq.requestId, approvedId)
    }

    @Test
    fun `test 12 room schema remains v2 and governance manifests are excluded from exportable backups`() = runBlocking {
        assertEquals(2, testDb.openHelper.readableDatabase.version)
        val backupJson = BackupRestoreService(testDb).createBackupJson()
        assertFalse(backupJson.contains(CoreGovernanceController.PREF_KEY_MANIFESTS))
        assertFalse(backupJson.contains(CoreGovernanceController.PREF_KEY_REQUESTS))
        assertFalse(backupJson.contains(CoreGovernanceController.PREF_KEY_EMERGENCY_STOP))
        // User exportable preferences still work normally
        testDb.appPreferenceDao().upsertPreference(
            AppPreferenceEntity(prefKey = "show_confidence_badges", prefValue = "true", valueType = "BOOLEAN", scope = "UI", isExportable = true)
        )
        val backupWithPref = BackupRestoreService(testDb).createBackupJson()
        assertTrue(backupWithPref.contains("show_confidence_badges"))
    }
}
