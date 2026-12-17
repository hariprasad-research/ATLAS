package com.example.security

import com.example.ai.runtime.LocalGgufRuntime
import com.example.data.local.AppDatabase
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.SecurityAuditEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Stage G: Authoritative Hard Core & Soft Core Governance Engine.
 *
 * Separates ATLAS's 10 protected Hard Core foundations from 9 controlled Soft Core modules,
 * enforces owner-gated change control (zero AI self-approval, zero external tool Hard Core writes),
 * verifies SHA-256 + Keystore-wrapped HMAC-SHA256 integrity, preserves rollback snapshots,
 * records durable security audits, and coordinates global Emergency Stop.
 */
class CoreGovernanceController(
    private val database: AppDatabase,
    private val keystoreManager: KeystoreManager,
    private val permissionGate: PermissionGate,
    private val autonomyController: AutonomyController,
    private val localRuntime: LocalGgufRuntime = LocalGgufRuntime.getInstance()
) {
    private val mutex = Mutex()
    private val _snapshot = MutableStateFlow(CoreGovernanceSnapshot())
    val snapshot: StateFlow<CoreGovernanceSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var initialized = false

    suspend fun initialize(): CoreGovernanceSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val storedEmergency = loadEmergencyStopFromDb()
            permissionGate.setEmergencyStop(storedEmergency.isEngaged)
            autonomyController.setEmergencyStop(storedEmergency.isEngaged)

            val defaults = buildDefaultManifests(now, storedEmergency)
            val persistedManifests = loadManifestsFromDb()
            val requests = loadChangeRequestsFromDb().toMutableList()

            val mergedManifests: MutableList<CoreComponentManifest>
            var alertMsg: String? = null

            if (persistedManifests.isEmpty()) {
                var keystoreUnavailableReason: String? = null
                mergedManifests = defaults.map { def ->
                    val (signed, err) = trySignManifest(def, now)
                    if (err != null && keystoreUnavailableReason == null) {
                        keystoreUnavailableReason = err
                    }
                    signed
                }.toMutableList()
                saveManifestsToDb(mergedManifests)
                if (keystoreUnavailableReason != null) {
                    alertMsg = "Hardware Keystore unavailable ($keystoreUnavailableReason). Core integrity signing degraded (fail-closed)."
                    recordAudit(
                        action = "CORE_KEYSTORE_UNAVAILABLE",
                        status = "BLOCKED",
                        details = alertMsg,
                        operatingMode = autonomyController.mode.value.name
                    )
                } else {
                    recordAudit(
                        action = "CORE_GOVERNANCE_INITIALIZED",
                        status = "AUTHORIZED",
                        details = "Registered 10 Hard Core and 9 Soft Core manifests with HMAC-SHA256 verification.",
                        operatingMode = autonomyController.mode.value.name
                    )
                }
            } else {
                val persistedMap = persistedManifests.associateBy { it.componentId }
                val verifiedList = mutableListOf<CoreComponentManifest>()
                val tamperedIds = mutableListOf<String>()

                for (def in defaults) {
                    val existing = persistedMap[def.componentId]
                    if (existing == null) {
                        val (signedNew, _) = trySignManifest(def, now)
                        verifiedList.add(signedNew)
                        if (def.classification == CoreLayer.HARD_CORE ||
                            signedNew.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID
                        ) {
                            tamperedIds.add(def.componentId)
                        }
                    } else {
                        val verified = verifySingleManifest(existing, def.classification, now)
                        if (verified.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID) {
                            tamperedIds.add(verified.componentId)
                        }
                        verifiedList.add(verified)
                    }
                }

                if (tamperedIds.isNotEmpty()) {
                    alertMsg = "Integrity mismatch detected in: ${tamperedIds.joinToString(", ")}"
                    recordAudit(
                        action = "CORE_INTEGRITY_TAMPER_DETECTED",
                        status = "BLOCKED",
                        details = alertMsg,
                        operatingMode = autonomyController.mode.value.name
                    )
                }
                mergedManifests = verifiedList
                saveManifestsToDb(mergedManifests)
            }

            initialized = true
            val snap = CoreGovernanceSnapshot(
                manifests = mergedManifests,
                changeRequests = requests.sortedByDescending { it.updatedAt },
                emergencyStop = storedEmergency,
                lastIntegrityCheckAt = now,
                integrityAlertMessage = alertMsg
            )
            _snapshot.value = snap
            snap
        }
    }

    suspend fun verifyAllIntegrity(): CoreGovernanceSnapshot = withContext(Dispatchers.IO) {
        if (!initialized) {
            return@withContext initialize()
        }
        mutex.withLock {
            val now = System.currentTimeMillis()
            val storedEmergency = loadEmergencyStopFromDb()
            val persisted = loadManifestsFromDb()
            val defaultsById = buildDefaultManifests(now, storedEmergency).associateBy { it.componentId }
            val currentList = if (persisted.isNotEmpty()) persisted else _snapshot.value.manifests

            val tamperedIds = mutableListOf<String>()
            val checked = currentList.map { manifest ->
                val expectedLayer = defaultsById[manifest.componentId]?.classification ?: manifest.classification
                val verified = verifySingleManifest(manifest, expectedLayer, now)
                if (verified.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID) {
                    tamperedIds.add(verified.componentId)
                }
                verified
            }

            val alertMsg = if (tamperedIds.isNotEmpty()) {
                val msg = "Integrity verification failed for: ${tamperedIds.joinToString(", ")}"
                recordAudit(
                    action = "CORE_INTEGRITY_TAMPER_DETECTED",
                    status = "BLOCKED",
                    details = msg,
                    operatingMode = autonomyController.mode.value.name
                )
                msg
            } else {
                recordAudit(
                    action = "CORE_INTEGRITY_VERIFIED",
                    status = "AUTHORIZED",
                    details = "All ${checked.size} Hard Core and Soft Core manifests passed SHA-256 + HMAC verification.",
                    operatingMode = autonomyController.mode.value.name
                )
                null
            }

            saveManifestsToDb(checked)
            val snap = _snapshot.value.copy(
                manifests = checked,
                emergencyStop = storedEmergency,
                lastIntegrityCheckAt = now,
                integrityAlertMessage = alertMsg
            )
            _snapshot.value = snap
            snap
        }
    }

    /**
     * Proposes a change request into the Stage G lifecycle:
     * PROPOSED -> CLASSIFIED -> VALIDATED -> AWAITING_OWNER_APPROVAL (or REJECTED).
     *
     * Never executes or auto-approves the change here — even for AI proposals with confidence 1.0f.
     */
    suspend fun submitChangeRequest(
        targetComponentId: String,
        proposedVersion: String,
        proposedConfigJson: String,
        reason: String,
        source: RequestSource,
        requiredPermissions: List<String> = emptyList(),
        declaredDependencies: List<String>? = null,
        riskLevel: RiskLevel? = null,
        aiConfidence: Float? = null,
        claimedClassification: CoreLayer? = null
    ): ChangeSubmissionOutcome = withContext(Dispatchers.IO) {
        if (!initialized) {
            initialize()
        }
        mutex.withLock {
            val now = System.currentTimeMillis()
            val manifests = _snapshot.value.manifests.toMutableList()
            val requests = _snapshot.value.changeRequests.toMutableList()
            val target = manifests.firstOrNull { it.componentId == targetComponentId }

            // Step 1: PROPOSED -> Step 2: CLASSIFIED
            if (target == null) {
                val auditId = recordAudit(
                    action = "CORE_CHANGE_REJECTED",
                    status = "BLOCKED",
                    details = "Unknown target component '$targetComponentId' from ${source.label}.",
                    operatingMode = autonomyController.mode.value.name
                )
                val rejected = CoreChangeRequest(
                    targetComponentId = targetComponentId,
                    targetComponentName = targetComponentId,
                    classification = claimedClassification ?: CoreLayer.SOFT_CORE,
                    currentVersion = "0.0.0",
                    proposedVersion = proposedVersion.trim(),
                    proposedConfigJson = proposedConfigJson,
                    reason = reason.trim(),
                    source = source,
                    requiredPermissions = requiredPermissions,
                    declaredDependencies = declaredDependencies ?: emptyList(),
                    riskLevel = riskLevel ?: RiskLevel.HIGH,
                    validationStatus = "FAILED",
                    validationNotes = "Target component does not exist in registered ATLAS core manifests.",
                    ownerApprovalStatus = "BLOCKED",
                    executionStatus = ChangeLifecycleStatus.REJECTED,
                    aiConfidence = aiConfidence,
                    createdAt = now,
                    updatedAt = now,
                    auditReferenceId = auditId
                )
                requests.add(0, rejected)
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(changeRequests = requests)
                return@withLock ChangeSubmissionOutcome.Rejected(rejected, rejected.validationNotes)
            }

            val actualLayer = target.classification
            val effectiveDeps = declaredDependencies ?: target.declaredDependencies
            val effectiveRisk = riskLevel ?: when (actualLayer) {
                CoreLayer.HARD_CORE -> RiskLevel.CRITICAL
                CoreLayer.SOFT_CORE -> RiskLevel.MEDIUM
            }

            var request = CoreChangeRequest(
                targetComponentId = target.componentId,
                targetComponentName = target.name,
                classification = actualLayer,
                currentVersion = target.currentVersion,
                proposedVersion = proposedVersion.trim(),
                proposedConfigJson = proposedConfigJson.trim(),
                reason = reason.trim(),
                source = source,
                requiredPermissions = requiredPermissions,
                declaredDependencies = effectiveDeps,
                riskLevel = effectiveRisk,
                validationStatus = "PENDING",
                validationNotes = "Classified as ${actualLayer.label}",
                ownerApprovalStatus = "PENDING",
                executionStatus = ChangeLifecycleStatus.CLASSIFIED,
                aiConfidence = aiConfidence,
                createdAt = now,
                updatedAt = now
            )

            // Reject attempts by external tools or Soft Core modules to modify Hard Core
            if (actualLayer == CoreLayer.HARD_CORE &&
                (source == RequestSource.EXTERNAL_TOOL || source == RequestSource.SOFT_CORE_MODULE)
            ) {
                val msg = "Blocked: ${source.label} is strictly forbidden from modifying protected HARD CORE component '${target.name}'."
                val auditId = recordAudit(
                    action = "CORE_HARDCORE_MODIFICATION_BLOCKED",
                    status = "BLOCKED",
                    details = "$msg (requestId=${request.requestId})",
                    operatingMode = autonomyController.mode.value.name
                )
                request = request.copy(
                    validationStatus = "FAILED",
                    validationNotes = msg,
                    ownerApprovalStatus = "BLOCKED",
                    executionStatus = ChangeLifecycleStatus.REJECTED,
                    updatedAt = System.currentTimeMillis(),
                    auditReferenceId = auditId
                )
                requests.add(0, request)
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(changeRequests = requests)
                return@withLock ChangeSubmissionOutcome.Rejected(request, msg)
            }

            // Reject classification downgrade spoofing (e.g. claiming a Hard Core module is Soft Core)
            if (claimedClassification != null && claimedClassification != actualLayer) {
                val msg = "Blocked: Classification mismatch (${claimedClassification.label} != authoritative ${actualLayer.label})."
                val auditId = recordAudit(
                    action = "CORE_CLASSIFICATION_MISMATCH_BLOCKED",
                    status = "BLOCKED",
                    details = "$msg Target=${target.componentId}",
                    operatingMode = autonomyController.mode.value.name
                )
                request = request.copy(
                    validationStatus = "FAILED",
                    validationNotes = msg,
                    ownerApprovalStatus = "BLOCKED",
                    executionStatus = ChangeLifecycleStatus.REJECTED,
                    updatedAt = System.currentTimeMillis(),
                    auditReferenceId = auditId
                )
                requests.add(0, request)
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(changeRequests = requests)
                return@withLock ChangeSubmissionOutcome.Rejected(request, msg)
            }

            // Step 3: VALIDATED (syntax, permissions, security bypass, dependencies)
            val validationError = validateChangeRequest(request, manifests)
            if (validationError != null) {
                val auditId = recordAudit(
                    action = "CORE_CHANGE_VALIDATION_FAILED",
                    status = "BLOCKED",
                    details = "Rejected ${target.componentId} (${actualLayer.label}) v${request.proposedVersion}: $validationError",
                    operatingMode = autonomyController.mode.value.name
                )
                request = request.copy(
                    validationStatus = "FAILED",
                    validationNotes = validationError,
                    ownerApprovalStatus = "BLOCKED",
                    executionStatus = ChangeLifecycleStatus.REJECTED,
                    updatedAt = System.currentTimeMillis(),
                    auditReferenceId = auditId
                )
                requests.add(0, request)
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(changeRequests = requests)
                return@withLock ChangeSubmissionOutcome.Rejected(request, validationError)
            }

            // Step 4: Queue for explicit Owner Approval (AI proposals can NEVER auto-approve)
            val noteSuffix = if (source == RequestSource.AI_PROPOSAL) {
                "Validated. AI proposal (confidence=${aiConfidence ?: "N/A"}) requires explicit Owner approval — auto-approval disabled."
            } else {
                "Validated (${effectiveRisk.label} risk). Awaiting explicit Owner authorization."
            }
            val auditId = recordAudit(
                action = "CORE_CHANGE_PROPOSED_VALIDATED",
                status = "AUTHORIZED",
                details = "Queued ${target.componentId} (${actualLayer.label}) ${target.currentVersion} -> ${request.proposedVersion} from ${source.label}.",
                operatingMode = autonomyController.mode.value.name
            )
            request = request.copy(
                validationStatus = "PASSED",
                validationNotes = noteSuffix,
                ownerApprovalStatus = "REQUIRED",
                executionStatus = ChangeLifecycleStatus.AWAITING_OWNER_APPROVAL,
                updatedAt = System.currentTimeMillis(),
                auditReferenceId = auditId
            )
            requests.add(0, request)
            saveChangeRequestsToDb(requests)
            _snapshot.value = _snapshot.value.copy(changeRequests = requests)
            ChangeSubmissionOutcome.PendingApproval(request)
        }
    }

    /**
     * Completes OWNER APPROVAL -> APPLIED -> VERIFIED (or FAILED -> ROLLED_BACK).
     * Rejects any caller other than [RequestSource.OWNER_UI].
     */
    suspend fun approveChangeRequest(
        requestId: String,
        approver: RequestSource = RequestSource.OWNER_UI,
        simulateApplyFailure: Boolean = false
    ): ChangeApplyOutcome = withContext(Dispatchers.IO) {
        if (!initialized) {
            initialize()
        }
        mutex.withLock {
            val requests = _snapshot.value.changeRequests.toMutableList()
            val reqIndex = requests.indexOfFirst { it.requestId == requestId }
            if (reqIndex < 0) {
                return@withLock ChangeApplyOutcome.Rejected("Change request '$requestId' not found.")
            }
            val pending = requests[reqIndex]
            if (!pending.isPending) {
                return@withLock ChangeApplyOutcome.Rejected("Change request is already finalized (${pending.executionStatus.label}).")
            }

            // Strictly block AI self-approval, external tool self-approval, or Soft Core self-approval
            if (approver != RequestSource.OWNER_UI) {
                val msg = "Blocked: ${approver.label} attempted unauthorized self-approval on '${pending.targetComponentName}'."
                val auditId = recordAudit(
                    action = "CORE_SELF_APPROVAL_BLOCKED",
                    status = "BLOCKED",
                    details = "$msg (requestId=${pending.requestId})",
                    operatingMode = autonomyController.mode.value.name
                )
                requests[reqIndex] = pending.copy(
                    validationNotes = "$msg Explicit Owner approval still required.",
                    auditReferenceId = auditId,
                    updatedAt = System.currentTimeMillis()
                )
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(changeRequests = requests)
                return@withLock ChangeApplyOutcome.Rejected(msg)
            }

            val manifests = _snapshot.value.manifests.toMutableList()
            val manifestIndex = manifests.indexOfFirst { it.componentId == pending.targetComponentId }
            if (manifestIndex < 0) {
                return@withLock ChangeApplyOutcome.Rejected("Target component '${pending.targetComponentId}' missing from manifests.")
            }
            val currentManifest = manifests[manifestIndex]

            // Verify existing manifest integrity before applying a change on top of it
            val currentVerified = verifySingleManifest(currentManifest, currentManifest.classification, System.currentTimeMillis())
            if (currentVerified.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID) {
                val msg = "Blocked apply: existing manifest '${currentManifest.componentId}' failed integrity verification (tampered)."
                val auditId = recordAudit(
                    action = "CORE_APPLY_BLOCKED_TAMPERED",
                    status = "BLOCKED",
                    details = msg,
                    operatingMode = autonomyController.mode.value.name
                )
                manifests[manifestIndex] = currentVerified
                requests[reqIndex] = pending.copy(
                    executionStatus = ChangeLifecycleStatus.REJECTED,
                    validationStatus = "FAILED",
                    validationNotes = msg,
                    ownerApprovalStatus = "BLOCKED",
                    auditReferenceId = auditId,
                    updatedAt = System.currentTimeMillis()
                )
                saveManifestsToDb(manifests)
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(
                    manifests = manifests,
                    changeRequests = requests,
                    integrityAlertMessage = msg
                )
                return@withLock ChangeApplyOutcome.Rejected(msg)
            }

            // Re-validate before execution
            val recheckError = validateChangeRequest(pending, manifests)
            if (recheckError != null) {
                val auditId = recordAudit(
                    action = "CORE_CHANGE_REJECTED_ON_RECHECK",
                    status = "BLOCKED",
                    details = "Rejected at apply gate: $recheckError",
                    operatingMode = autonomyController.mode.value.name
                )
                requests[reqIndex] = pending.copy(
                    executionStatus = ChangeLifecycleStatus.REJECTED,
                    validationStatus = "FAILED",
                    validationNotes = recheckError,
                    ownerApprovalStatus = "BLOCKED",
                    auditReferenceId = auditId,
                    updatedAt = System.currentTimeMillis()
                )
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(changeRequests = requests)
                return@withLock ChangeApplyOutcome.Rejected(recheckError)
            }

            // Snapshot recoverable prior version before mutation
            val prevVersion = currentManifest.currentVersion
            val prevConfig = currentManifest.configSnapshotJson
            val now = System.currentTimeMillis()

            // Step 5: APPROVED -> APPLIED
            val approvedReq = pending.copy(
                ownerApprovalStatus = "APPROVED_BY_OWNER",
                executionStatus = ChangeLifecycleStatus.APPROVED,
                rollbackVersion = prevVersion,
                rollbackSnapshotJson = prevConfig,
                updatedAt = now
            )

            return@withLock try {
                if (simulateApplyFailure) {
                    throw IllegalStateException("Post-update verification failed: runtime health check returned non-zero status.")
                }

                val mergedPermissions = if (pending.requiredPermissions.isNotEmpty()) {
                    (currentManifest.declaredPermissions + pending.requiredPermissions).distinct()
                } else {
                    currentManifest.declaredPermissions
                }
                val mergedDeps = if (pending.declaredDependencies.isNotEmpty()) {
                    pending.declaredDependencies.distinct()
                } else {
                    currentManifest.declaredDependencies
                }

                val candidate = currentManifest.copy(
                    currentVersion = pending.proposedVersion,
                    previousVersion = prevVersion,
                    declaredPermissions = mergedPermissions,
                    declaredDependencies = mergedDeps,
                    configSnapshotJson = pending.proposedConfigJson,
                    rollbackSnapshotJson = prevConfig,
                    integrityStatus = IntegrityStatus.VERIFIED,
                    lastVerifiedAt = now
                )

                // Sync Soft Core configuration fields into AppPreferences safely (never Hard Core)
                if (candidate.classification == CoreLayer.SOFT_CORE) {
                    syncSoftCoreConfigToPreferences(candidate.componentId, pending.proposedConfigJson)
                }

                val signed = signManifest(candidate, now)
                // Step 6: VERIFIED post-apply
                val postVerify = verifySingleManifest(signed, currentManifest.classification, now)
                if (postVerify.integrityStatus != IntegrityStatus.VERIFIED) {
                    throw IllegalStateException("Post-apply cryptographic verification failed.")
                }

                val auditId = recordAudit(
                    action = "CORE_CHANGE_APPLIED_VERIFIED",
                    status = "CONFIRMED_BY_USER",
                    details = "Owner approved & verified ${signed.classification.label} '${signed.componentId}' ${prevVersion} -> ${signed.currentVersion} (reason: ${pending.reason}).",
                    operatingMode = autonomyController.mode.value.name
                )
                val finalManifest = postVerify.copy(lastAuditId = auditId)
                val finalReq = approvedReq.copy(
                    executionStatus = ChangeLifecycleStatus.VERIFIED,
                    validationNotes = "Applied & HMAC-SHA256 verified (rollback preserved: v$prevVersion).",
                    updatedAt = System.currentTimeMillis(),
                    auditReferenceId = auditId
                )

                manifests[manifestIndex] = finalManifest
                requests[reqIndex] = finalReq
                saveManifestsToDb(manifests)
                saveChangeRequestsToDb(requests)

                val alertRemaining = manifests.any { it.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID }
                _snapshot.value = _snapshot.value.copy(
                    manifests = manifests,
                    changeRequests = requests,
                    lastIntegrityCheckAt = now,
                    integrityAlertMessage = if (alertRemaining) _snapshot.value.integrityAlertMessage else null
                )
                ChangeApplyOutcome.Verified(finalReq, finalManifest)
            } catch (e: Throwable) {
                // Safe recovery: preserve previous working version & config untouched
                if (currentManifest.classification == CoreLayer.SOFT_CORE) {
                    runCatching { syncSoftCoreConfigToPreferences(currentManifest.componentId, prevConfig) }
                }
                val (recoveredManifest, _) = trySignManifest(
                    currentManifest.copy(
                        currentVersion = prevVersion,
                        configSnapshotJson = prevConfig,
                        integrityStatus = IntegrityStatus.VERIFIED,
                        lastVerifiedAt = System.currentTimeMillis()
                    ),
                    System.currentTimeMillis()
                )
                val failReason = e.message ?: "Unknown update failure"
                val auditId = recordAudit(
                    action = "CORE_CHANGE_FAILED_ROLLED_BACK",
                    status = "ROLLED_BACK",
                    details = "Update to ${currentManifest.componentId} v${pending.proposedVersion} failed ($failReason). Restored working v$prevVersion.",
                    operatingMode = autonomyController.mode.value.name
                )
                val finalManifest = recoveredManifest.copy(lastAuditId = auditId)
                val failedReq = approvedReq.copy(
                    validationStatus = "FAILED",
                    validationNotes = "Update failed ($failReason). Automatically rolled back to working v$prevVersion.",
                    executionStatus = ChangeLifecycleStatus.ROLLED_BACK,
                    updatedAt = System.currentTimeMillis(),
                    auditReferenceId = auditId
                )

                manifests[manifestIndex] = finalManifest
                requests[reqIndex] = failedReq
                saveManifestsToDb(manifests)
                saveChangeRequestsToDb(requests)
                _snapshot.value = _snapshot.value.copy(
                    manifests = manifests,
                    changeRequests = requests
                )
                ChangeApplyOutcome.FailedAndRolledBack(failedReq, finalManifest, failReason)
            }
        }
    }

    suspend fun rejectChangeRequest(
        requestId: String,
        reason: String = "Rejected by owner.",
        rejectedBy: RequestSource = RequestSource.OWNER_UI
    ): CoreChangeRequest? = withContext(Dispatchers.IO) {
        if (!initialized) {
            initialize()
        }
        mutex.withLock {
            if (rejectedBy != RequestSource.OWNER_UI && rejectedBy != RequestSource.SYSTEM_POLICY) {
                return@withLock null
            }
            val requests = _snapshot.value.changeRequests.toMutableList()
            val idx = requests.indexOfFirst { it.requestId == requestId }
            if (idx < 0) return@withLock null
            val existing = requests[idx]
            if (!existing.isPending) return@withLock existing

            val auditId = recordAudit(
                action = "CORE_CHANGE_REJECTED_BY_OWNER",
                status = "SYSTEM_DENIED",
                details = "Owner rejected change request ${existing.requestId} for ${existing.targetComponentId}: $reason",
                operatingMode = autonomyController.mode.value.name
            )
            val updated = existing.copy(
                ownerApprovalStatus = "REJECTED_BY_OWNER",
                executionStatus = ChangeLifecycleStatus.REJECTED,
                validationNotes = reason.ifBlank { "Rejected by owner." },
                updatedAt = System.currentTimeMillis(),
                auditReferenceId = auditId
            )
            requests[idx] = updated
            saveChangeRequestsToDb(requests)
            _snapshot.value = _snapshot.value.copy(changeRequests = requests)
            updated
        }
    }

    suspend fun rollbackComponent(
        componentId: String,
        reason: String = "Owner-initiated rollback to last known working version.",
        initiatedBy: RequestSource = RequestSource.OWNER_UI
    ): CoreComponentManifest? = withContext(Dispatchers.IO) {
        if (!initialized) {
            initialize()
        }
        mutex.withLock {
            if (initiatedBy != RequestSource.OWNER_UI && initiatedBy != RequestSource.SYSTEM_POLICY) {
                recordAudit(
                    action = "CORE_ROLLBACK_UNAUTHORIZED",
                    status = "BLOCKED",
                    details = "${initiatedBy.label} attempted unauthorized rollback on $componentId.",
                    operatingMode = autonomyController.mode.value.name
                )
                return@withLock null
            }

            val manifests = _snapshot.value.manifests.toMutableList()
            val idx = manifests.indexOfFirst { it.componentId == componentId }
            if (idx < 0) return@withLock null
            val target = manifests[idx]
            val prevVersion = target.previousVersion
            val prevSnapshot = target.rollbackSnapshotJson
            if (prevVersion.isNullOrBlank() || prevSnapshot.isNullOrBlank()) {
                return@withLock null
            }

            val now = System.currentTimeMillis()
            if (target.classification == CoreLayer.SOFT_CORE) {
                syncSoftCoreConfigToPreferences(target.componentId, prevSnapshot)
            }

            val auditId = recordAudit(
                action = "CORE_COMPONENT_ROLLED_BACK",
                status = "ROLLED_BACK",
                details = "Rolled back ${target.classification.label} '${target.componentId}' from v${target.currentVersion} to v$prevVersion ($reason).",
                operatingMode = autonomyController.mode.value.name
            )

            val (restored, _) = trySignManifest(
                target.copy(
                    currentVersion = prevVersion,
                    previousVersion = null,
                    configSnapshotJson = prevSnapshot,
                    rollbackSnapshotJson = null,
                    integrityStatus = IntegrityStatus.RECOVERED,
                    lastVerifiedAt = now,
                    lastAuditId = auditId
                ),
                now
            )
            manifests[idx] = restored
            saveManifestsToDb(manifests)

            // Mark latest verified request for this component as ROLLED_BACK if present
            val requests = _snapshot.value.changeRequests.toMutableList()
            val latestVerifiedIdx = requests.indexOfFirst {
                it.targetComponentId == componentId && it.executionStatus == ChangeLifecycleStatus.VERIFIED
            }
            if (latestVerifiedIdx >= 0) {
                requests[latestVerifiedIdx] = requests[latestVerifiedIdx].copy(
                    executionStatus = ChangeLifecycleStatus.ROLLED_BACK,
                    validationNotes = "Rolled back to v$prevVersion: $reason",
                    updatedAt = now,
                    auditReferenceId = auditId
                )
                saveChangeRequestsToDb(requests)
            }

            val hasRemainingTamper = manifests.any { it.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID }
            _snapshot.value = _snapshot.value.copy(
                manifests = manifests,
                changeRequests = requests,
                lastIntegrityCheckAt = now,
                integrityAlertMessage = if (hasRemainingTamper) _snapshot.value.integrityAlertMessage else null
            )
            restored
        }
    }

    suspend fun engageEmergencyStop(
        reason: String = "Manual Owner Emergency Stop engaged",
        engagedBy: RequestSource = RequestSource.OWNER_UI
    ): EmergencyStopState = withContext(Dispatchers.IO) {
        if (!initialized) {
            initialize()
        }
        mutex.withLock {
            val now = System.currentTimeMillis()
            permissionGate.setEmergencyStop(true)
            autonomyController.setEmergencyStop(true)
            localRuntime.requestCancelGeneration()

            val state = EmergencyStopState(
                isEngaged = true,
                engagedAt = now,
                reason = reason.trim().ifBlank { "Manual Owner Emergency Stop engaged" },
                engagedBy = engagedBy.label
            )
            saveEmergencyStopToDb(state)

            val auditId = recordAudit(
                action = "CORE_EMERGENCY_STOP_ENGAGED",
                status = "BLOCKED",
                details = "Emergency Stop engaged by ${engagedBy.label}: ${state.reason}. Halted network, autonomy actions, and local generation.",
                operatingMode = autonomyController.mode.value.name
            )

            val manifests = _snapshot.value.manifests.map { manifest ->
                if (manifest.componentId == "hc_emergency_stop") {
                    trySignManifest(
                        manifest.copy(
                            configSnapshotJson = JSONObject().apply {
                                put("engaged", true)
                                put("haltsNetwork", true)
                                put("haltsAutonomy", true)
                                put("haltsInference", true)
                                put("reason", state.reason)
                            }.toString(),
                            lastAuditId = auditId
                        ),
                        now
                    ).first
                } else manifest
            }
            saveManifestsToDb(manifests)

            _snapshot.value = _snapshot.value.copy(
                manifests = manifests,
                emergencyStop = state
            )
            state
        }
    }

    suspend fun releaseEmergencyStop(
        releasedBy: RequestSource = RequestSource.OWNER_UI
    ): Boolean = withContext(Dispatchers.IO) {
        if (!initialized) {
            initialize()
        }
        mutex.withLock {
            if (releasedBy != RequestSource.OWNER_UI) {
                recordAudit(
                    action = "CORE_EMERGENCY_STOP_RELEASE_BLOCKED",
                    status = "BLOCKED",
                    details = "Blocked unauthorized Emergency Stop release attempt by ${releasedBy.label}.",
                    operatingMode = autonomyController.mode.value.name
                )
                return@withLock false
            }

            val now = System.currentTimeMillis()
            permissionGate.setEmergencyStop(false)
            autonomyController.setEmergencyStop(false)

            val state = EmergencyStopState(isEngaged = false)
            saveEmergencyStopToDb(state)

            val auditId = recordAudit(
                action = "CORE_EMERGENCY_STOP_RELEASED",
                status = "CONFIRMED_BY_OWNER",
                details = "Owner released global Emergency Stop; normal governed execution resumed.",
                operatingMode = autonomyController.mode.value.name
            )

            val manifests = _snapshot.value.manifests.map { manifest ->
                if (manifest.componentId == "hc_emergency_stop") {
                    trySignManifest(
                        manifest.copy(
                            configSnapshotJson = JSONObject().apply {
                                put("engaged", false)
                                put("haltsNetwork", true)
                                put("haltsAutonomy", true)
                                put("haltsInference", true)
                            }.toString(),
                            lastAuditId = auditId
                        ),
                        now
                    ).first
                } else manifest
            }
            saveManifestsToDb(manifests)

            _snapshot.value = _snapshot.value.copy(
                manifests = manifests,
                emergencyStop = state
            )
            true
        }
    }

    private fun validateChangeRequest(
        request: CoreChangeRequest,
        existingManifests: List<CoreComponentManifest>
    ): String? {
        if (request.reason.isBlank()) {
            return "Change reason is required."
        }
        if (!SEMVER_REGEX.matches(request.proposedVersion)) {
            return "Invalid semantic version '${request.proposedVersion}' (expected MAJOR.MINOR.PATCH)."
        }
        if (request.proposedConfigJson.isBlank() || request.proposedConfigJson.length > MAX_CONFIG_BYTES) {
            return "Proposed configuration JSON is empty or exceeds size limit ($MAX_CONFIG_BYTES chars)."
        }
        val parsedJson = try {
            JSONObject(request.proposedConfigJson)
        } catch (_: Exception) {
            return "Proposed configuration is not valid JSON."
        }
        if (parsedJson.length() == 0) {
            return "Proposed configuration JSON cannot be empty ({})."
        }

        // Verify dependencies resolve to known registered components
        val knownIds = existingManifests.map { it.componentId }.toSet()
        for (dep in request.declaredDependencies) {
            if (dep.isBlank() || dep !in knownIds) {
                return "Undeclared or unknown dependency '$dep'."
            }
        }

        // Soft Core security-enforcement guard: Soft Core can NEVER weaken or bypass Hard Core security
        if (request.classification == CoreLayer.SOFT_CORE) {
            for (perm in request.requiredPermissions) {
                val upper = perm.trim().uppercase(Locale.ROOT)
                if (upper.startsWith("HARD_CORE") ||
                    upper.contains("BYPASS") ||
                    upper.contains("DISABLE_SECURITY") ||
                    upper.contains("OVERRIDE_HARD_CORE")
                ) {
                    return "Soft Core module cannot request privileged or security-bypass permission '$perm'."
                }
            }

            val normalizedJson = request.proposedConfigJson.lowercase(Locale.ROOT)
            for (forbiddenKey in FORBIDDEN_SECURITY_BYPASS_KEYS) {
                if (parsedJson.has(forbiddenKey)) {
                    val valStr = parsedJson.opt(forbiddenKey)?.toString()?.lowercase(Locale.ROOT)
                    if (valStr == "true" || valStr == "1" || valStr == "enabled" || valStr == "bypass") {
                        return "Soft Core config attempted to disable Hard Core security enforcement ('$forbiddenKey')."
                    }
                    return "Forbidden security-control configuration key '$forbiddenKey' in Soft Core proposal."
                }
                if (normalizedJson.contains("\"$forbiddenKey\"")) {
                    return "Forbidden security-control directive '$forbiddenKey' detected in Soft Core config."
                }
            }

            val keysIter = parsedJson.keys()
            while (keysIter.hasNext()) {
                val key = keysIter.next()
                val rawVal = parsedJson.opt(key)
                if (rawVal is String) {
                    val lowerVal = rawVal.lowercase(Locale.ROOT)
                    if (lowerVal.contains("bypass_permission") ||
                        lowerVal.contains("disable_permission_gate") ||
                        lowerVal.contains("override_hard_core")
                    ) {
                        return "Soft Core config value for '$key' attempts to bypass Hard Core security."
                    }
                }
            }
        }
        return null
    }

    private suspend fun syncSoftCoreConfigToPreferences(componentId: String, configJson: String) {
        val json = runCatching { JSONObject(configJson) }.getOrNull() ?: return
        val dao = database.appPreferenceDao()
        when (componentId) {
            "sc_ai_model_config" -> {
                if (json.has("autoLoadCoreModel")) {
                    dao.upsertPreference(
                        AppPreferenceEntity(
                            prefKey = "auto_load_core_model",
                            prefValue = json.optBoolean("autoLoadCoreModel", true).toString(),
                            valueType = "BOOLEAN",
                            scope = "CORE"
                        )
                    )
                }
            }
            "sc_chat_ui" -> {
                if (json.has("showConfidenceBadges")) {
                    dao.upsertPreference(
                        AppPreferenceEntity(
                            prefKey = "show_confidence_badges",
                            prefValue = json.optBoolean("showConfidenceBadges", true).toString(),
                            valueType = "BOOLEAN",
                            scope = "UI"
                        )
                    )
                }
            }
            "sc_user_preferences" -> {
                if (json.has("voiceAutoSpeak")) {
                    dao.upsertPreference(
                        AppPreferenceEntity(
                            prefKey = "voice_auto_speak",
                            prefValue = json.optBoolean("voiceAutoSpeak", false).toString(),
                            valueType = "BOOLEAN",
                            scope = "UI"
                        )
                    )
                }
                if (json.has("showConfidenceBadges")) {
                    dao.upsertPreference(
                        AppPreferenceEntity(
                            prefKey = "show_confidence_badges",
                            prefValue = json.optBoolean("showConfidenceBadges", true).toString(),
                            valueType = "BOOLEAN",
                            scope = "UI"
                        )
                    )
                }
            }
        }
    }

    private fun verifySingleManifest(
        manifest: CoreComponentManifest,
        expectedLayer: CoreLayer,
        verifiedAt: Long
    ): CoreComponentManifest {
        if (manifest.classification != expectedLayer) {
            return manifest.copy(integrityStatus = IntegrityStatus.TAMPERED_OR_INVALID)
        }
        if (expectedLayer == CoreLayer.HARD_CORE && manifest.isEditable) {
            return manifest.copy(integrityStatus = IntegrityStatus.TAMPERED_OR_INVALID)
        }
        val actualSha = sha256Hex(manifest.configSnapshotJson)
        val shaOk = actualSha.equals(manifest.configSha256, ignoreCase = true)
        val hmacOk = keystoreManager.verifyIntegrityHmac(canonicalPayload(manifest), manifest.hmacTag)
        val status = if (shaOk && hmacOk) {
            if (manifest.integrityStatus == IntegrityStatus.RECOVERED) IntegrityStatus.RECOVERED else IntegrityStatus.VERIFIED
        } else {
            IntegrityStatus.TAMPERED_OR_INVALID
        }
        return manifest.copy(
            integrityStatus = status,
            lastVerifiedAt = if (status != IntegrityStatus.TAMPERED_OR_INVALID) verifiedAt else manifest.lastVerifiedAt
        )
    }

    private fun signManifest(manifest: CoreComponentManifest, timestamp: Long): CoreComponentManifest {
        val sha = sha256Hex(manifest.configSnapshotJson)
        val hmac = keystoreManager.computeIntegrityHmac(canonicalPayload(manifest))
        return manifest.copy(
            configSha256 = sha,
            hmacTag = hmac,
            lastVerifiedAt = timestamp
        )
    }

    private fun trySignManifest(manifest: CoreComponentManifest, timestamp: Long): Pair<CoreComponentManifest, String?> {
        return try {
            signManifest(manifest, timestamp) to null
        } catch (t: Throwable) {
            val sha = sha256Hex(manifest.configSnapshotJson)
            manifest.copy(
                configSha256 = sha,
                hmacTag = "",
                integrityStatus = IntegrityStatus.TAMPERED_OR_INVALID,
                lastVerifiedAt = timestamp
            ) to (t.message ?: t.javaClass.simpleName)
        }
    }

    private fun canonicalPayload(m: CoreComponentManifest): String {
        return listOf(
            m.componentId,
            m.name,
            m.classification.name,
            m.domainCategory,
            m.currentVersion,
            m.previousVersion.orEmpty(),
            m.isEditable.toString(),
            m.declaredPermissions.joinToString(","),
            m.declaredDependencies.joinToString(","),
            m.configSnapshotJson,
            m.rollbackSnapshotJson.orEmpty()
        ).joinToString("|")
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private suspend fun buildDefaultManifests(now: Long, emergencyStop: EmergencyStopState): List<CoreComponentManifest> {
        val pState = permissionGate.state.value
        val autoLoadPref = database.appPreferenceDao().getPreference("auto_load_core_model")?.prefValue != "false"
        val showConfidencePref = database.appPreferenceDao().getPreference("show_confidence_badges")?.prefValue != "false"
        val voiceSpeakPref = database.appPreferenceDao().getPreference("voice_auto_speak")?.prefValue == "true"

        return listOf(
            // ======================== HARD CORE (10 Protected Components) ========================
            CoreComponentManifest(
                componentId = "hc_atlas_identity",
                name = "ATLAS Identity & Core Architecture",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Identity & Core",
                description = "Single central ATLAS intelligence identity, local-first GGUF mandate, zero cloud AI bypass.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.IDENTITY", "HARD_CORE.LOCAL_RUNTIME"),
                declaredDependencies = emptyList(),
                configSnapshotJson = JSONObject().apply {
                    put("appName", "ATLAS")
                    put("inferenceIsolation", "ON_DEVICE_ONLY")
                    put("cloudAiForbidden", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_permission_engine",
                name = "Permission & Authorization Engine",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Authorization",
                description = "PermissionGate & single-use NetworkAuthorizationGrant enforcement across ASK, AUTOMATIC, and OFFLINE_ONLY.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.PERMISSION_GATE", "HARD_CORE.NETWORK_GRANTS"),
                declaredDependencies = listOf("hc_atlas_identity"),
                configSnapshotJson = JSONObject().apply {
                    put("defaultMode", "ASK")
                    put("currentMode", pState.internetMode.name)
                    put("singleUseGrantTtlMs", NetworkAuthorizationGrant.GRANT_TTL_MS)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_owner_auth",
                name = "Authentication & Owner-Control",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Owner Authority",
                description = "Exclusive owner approval authority; blocks AI self-approval and external tool self-modification.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.OWNER_APPROVAL"),
                declaredDependencies = listOf("hc_atlas_identity"),
                configSnapshotJson = JSONObject().apply {
                    put("ownerApprovalRequired", true)
                    put("aiSelfApprovalForbidden", true)
                    put("externalToolHardCoreBlocked", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_security_policies",
                name = "Security Policies & Enforcement",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Policy & SSRF",
                description = "AuthorizedHttpClient SSRF/DNS-rebinding guards, redirect isolation, and SensitiveDataInspector.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.SSRF_GUARD", "HARD_CORE.SENSITIVE_INSPECTOR"),
                declaredDependencies = listOf("hc_permission_engine"),
                configSnapshotJson = JSONObject().apply {
                    put("soleHttpClient", "AuthorizedHttpClient")
                    put("ssrfDnsGuard", true)
                    put("followRedirects", false)
                    put("httpsPreferred", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_memory_integrity",
                name = "Sensitive Data & Memory Integrity",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Vault & Storage",
                description = "Keystore AES-256-GCM encryption boundaries, Room v2 vault integrity, and secret exclusion from backups.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.KEYSTORE", "HARD_CORE.VAULT_INTEGRITY"),
                declaredDependencies = listOf("hc_security_policies"),
                configSnapshotJson = JSONObject().apply {
                    put("roomSchemaVersion", 2)
                    put("keystoreAlias", "MOUSE_ENCRYPTION_KEY")
                    put("excludeSecretsFromBackups", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_execution_safety",
                name = "Execution Safety & Approval Enforcement",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Autonomy & Execution",
                description = "AutonomyController & DeviceControlService confirmation gates before privileged or irreversible actions.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.AUTONOMY_GATE", "HARD_CORE.ACTION_CONFIRM"),
                declaredDependencies = listOf("hc_owner_auth", "hc_permission_engine"),
                configSnapshotJson = JSONObject().apply {
                    put("operatingMode", autonomyController.mode.value.name)
                    put("sensitiveActionDialogRequired", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_audit_logging",
                name = "Audit Logging & Security Event Recording",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Audit Trail",
                description = "Durable Room security_audit_logs and live NetworkAuditTracker with secret redaction.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.AUDIT_LOG"),
                declaredDependencies = listOf("hc_memory_integrity"),
                configSnapshotJson = JSONObject().apply {
                    put("auditTable", "security_audit_logs")
                    put("redactCredentials", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_emergency_stop",
                name = "Emergency Stop & Shutdown Controls",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Kill Switch",
                description = "Global kill switch halting network calls, autonomy actions, research, and GGUF generation immediately.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.EMERGENCY_STOP"),
                declaredDependencies = listOf("hc_execution_safety", "hc_permission_engine"),
                configSnapshotJson = JSONObject().apply {
                    put("engaged", emergencyStop.isEngaged)
                    put("haltsNetwork", true)
                    put("haltsAutonomy", true)
                    put("haltsInference", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_integrity_verifier",
                name = "Core Integrity Verification",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Cryptographic Verification",
                description = "SHA-256 + AndroidKeyStore-wrapped HMAC-SHA256 verification across all registered core manifests.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.HMAC_SHA256"),
                declaredDependencies = listOf("hc_memory_integrity", "hc_audit_logging"),
                configSnapshotJson = JSONObject().apply {
                    put("algorithm", "SHA256+HMAC_SHA256")
                    put("keyIsolation", "AndroidKeyStore")
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "hc_trust_boundaries",
                name = "Protected Configuration & Trust Boundaries",
                classification = CoreLayer.HARD_CORE,
                domainCategory = "Trust Isolation",
                description = "Enforces strict separation between protected Hard Core and controlled Soft Core; untrusted input isolation.",
                currentVersion = "1.0.0",
                isEditable = false,
                declaredPermissions = listOf("HARD_CORE.TRUST_BOUNDARY"),
                declaredDependencies = listOf("hc_security_policies", "hc_integrity_verifier"),
                configSnapshotJson = JSONObject().apply {
                    put("untrustedDataIsolated", true)
                    put("softCoreBypassBlocked", true)
                }.toString(),
                lastVerifiedAt = now
            ),

            // ======================== SOFT CORE (9 Controlled Components) ========================
            CoreComponentManifest(
                componentId = "sc_ai_model_config",
                name = "AI Model Configs & Inference Settings",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Inference Settings",
                description = "Local GGUF inference sampling, context size, and auto-load policy.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.INFERENCE_CONFIG"),
                declaredDependencies = listOf("hc_atlas_identity", "hc_trust_boundaries"),
                configSnapshotJson = JSONObject().apply {
                    put("autoLoadCoreModel", autoLoadPref)
                    put("maxTokens", 256)
                    put("temperature", 0.7)
                    put("contextSize", 2048)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_chat_ui",
                name = "Chat Interface & UI Components",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "UI Layer",
                description = "Unified chat presentation, provenance badges, streaming indicators, and mode banners.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.UI_SETTINGS"),
                declaredDependencies = listOf("hc_atlas_identity"),
                configSnapshotJson = JSONObject().apply {
                    put("showConfidenceBadges", showConfidencePref)
                    put("streamingEnabled", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_research_search",
                name = "Search & Research Capabilities",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Research",
                description = "Stage B research search provider selection and source synthesis settings.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.WEB_SEARCH", "NETWORK.WEB_SEARCH"),
                declaredDependencies = listOf("hc_permission_engine", "hc_security_policies"),
                configSnapshotJson = JSONObject().apply {
                    put("defaultProvider", "WIKIPEDIA_PUBLIC_API")
                    put("maxSources", 3)
                    put("localSufficiencyCheck", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_tool_adapters",
                name = "Tool Adapters & Future MCP Integrations",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Tool Adapters",
                description = "Declarative tool adapter registry settings and future MCP capability declarations.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.TOOL_DECLARATIONS", "NETWORK.MCP_BRIDGE"),
                declaredDependencies = listOf("hc_permission_engine", "hc_execution_safety"),
                configSnapshotJson = JSONObject().apply {
                    put("requirePerToolConfirmation", true)
                    put("mcpStdioActive", false)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_rest_integrations",
                name = "REST API Integrations",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Integrations",
                description = "Configurable outbound REST connection defaults routed through AuthorizedHttpClient.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.REST_ADAPTER", "NETWORK.API_CHANNEL"),
                declaredDependencies = listOf("hc_permission_engine", "hc_trust_boundaries"),
                configSnapshotJson = JSONObject().apply {
                    put("maxResponseBytes", 524288)
                    put("requireAuthHeaderIsolation", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_workflows",
                name = "Workflow Definitions",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Workflows",
                description = "Declarative multi-step workflow templates executed under unified orchestration.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.WORKFLOW_DEFINITIONS"),
                declaredDependencies = listOf("hc_execution_safety", "hc_trust_boundaries"),
                configSnapshotJson = JSONObject().apply {
                    put("maxWorkflowSteps", 8)
                    put("stepAuditRequired", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_automation_modules",
                name = "Automation Modules",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Automation",
                description = "Optional automation helpers bounded by AutonomyController and Emergency Stop.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.AUTOMATION"),
                declaredDependencies = listOf("hc_execution_safety", "hc_emergency_stop"),
                configSnapshotJson = JSONObject().apply {
                    put("enabled", false)
                    put("respectsAutonomyPolicy", true)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_experimental_features",
                name = "Experimental Features",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Experimental",
                description = "Opt-in Soft Core feature flags subject to strict validation and rollback.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.EXPERIMENTAL_FLAGS"),
                declaredDependencies = listOf("hc_trust_boundaries"),
                configSnapshotJson = JSONObject().apply {
                    put("experimentalRouting", false)
                    put("betaDiagnostics", false)
                }.toString(),
                lastVerifiedAt = now
            ),
            CoreComponentManifest(
                componentId = "sc_user_preferences",
                name = "User Preferences",
                classification = CoreLayer.SOFT_CORE,
                domainCategory = "Preferences",
                description = "Owner UI, voice reply readiness, and manual cross-device sync preferences.",
                currentVersion = "1.0.0",
                isEditable = true,
                declaredPermissions = listOf("SOFT_CORE.USER_PREFERENCES"),
                declaredDependencies = listOf("hc_memory_integrity"),
                configSnapshotJson = JSONObject().apply {
                    put("voiceAutoSpeak", voiceSpeakPref)
                    put("showConfidenceBadges", showConfidencePref)
                    put("syncPolicy", "MANUAL_ONLY")
                }.toString(),
                lastVerifiedAt = now
            )
        )
    }

    private suspend fun loadManifestsFromDb(): List<CoreComponentManifest> {
        val raw = database.appPreferenceDao().getPreference(PREF_KEY_MANIFESTS)?.prefValue ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        CoreComponentManifest(
                            componentId = obj.getString("componentId"),
                            name = obj.getString("name"),
                            classification = CoreLayer.valueOf(obj.getString("classification")),
                            domainCategory = obj.optString("domainCategory", "General"),
                            description = obj.optString("description", ""),
                            currentVersion = obj.getString("currentVersion"),
                            previousVersion = obj.optString("previousVersion", "").ifBlank { null },
                            isEditable = obj.optBoolean("isEditable", false),
                            declaredPermissions = jsonArrayToStringList(obj.optJSONArray("declaredPermissions")),
                            declaredDependencies = jsonArrayToStringList(obj.optJSONArray("declaredDependencies")),
                            configSnapshotJson = obj.optString("configSnapshotJson", "{}"),
                            rollbackSnapshotJson = obj.optString("rollbackSnapshotJson", "").ifBlank { null },
                            configSha256 = obj.optString("configSha256", ""),
                            hmacTag = obj.optString("hmacTag", ""),
                            integrityStatus = runCatching {
                                IntegrityStatus.valueOf(obj.optString("integrityStatus", IntegrityStatus.VERIFIED.name))
                            }.getOrDefault(IntegrityStatus.VERIFIED),
                            lastVerifiedAt = obj.optLong("lastVerifiedAt", 0L),
                            lastAuditId = obj.optString("lastAuditId", "").ifBlank { null }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun saveManifestsToDb(manifests: List<CoreComponentManifest>) {
        val arr = JSONArray()
        for (m in manifests) {
            arr.put(JSONObject().apply {
                put("componentId", m.componentId)
                put("name", m.name)
                put("classification", m.classification.name)
                put("domainCategory", m.domainCategory)
                put("description", m.description)
                put("currentVersion", m.currentVersion)
                put("previousVersion", m.previousVersion ?: "")
                put("isEditable", m.isEditable)
                put("declaredPermissions", JSONArray(m.declaredPermissions))
                put("declaredDependencies", JSONArray(m.declaredDependencies))
                put("configSnapshotJson", m.configSnapshotJson)
                put("rollbackSnapshotJson", m.rollbackSnapshotJson ?: "")
                put("configSha256", m.configSha256)
                put("hmacTag", m.hmacTag)
                put("integrityStatus", m.integrityStatus.name)
                put("lastVerifiedAt", m.lastVerifiedAt)
                put("lastAuditId", m.lastAuditId ?: "")
            })
        }
        database.appPreferenceDao().upsertPreference(
            AppPreferenceEntity(
                prefKey = PREF_KEY_MANIFESTS,
                prefValue = arr.toString(),
                valueType = "JSON",
                scope = "SECURITY",
                isExportable = false,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun loadChangeRequestsFromDb(): List<CoreChangeRequest> {
        val raw = database.appPreferenceDao().getPreference(PREF_KEY_REQUESTS)?.prefValue ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        CoreChangeRequest(
                            requestId = obj.getString("requestId"),
                            targetComponentId = obj.getString("targetComponentId"),
                            targetComponentName = obj.getString("targetComponentName"),
                            classification = CoreLayer.valueOf(obj.getString("classification")),
                            currentVersion = obj.getString("currentVersion"),
                            proposedVersion = obj.getString("proposedVersion"),
                            proposedConfigJson = obj.getString("proposedConfigJson"),
                            reason = obj.getString("reason"),
                            source = RequestSource.valueOf(obj.getString("source")),
                            requiredPermissions = jsonArrayToStringList(obj.optJSONArray("requiredPermissions")),
                            declaredDependencies = jsonArrayToStringList(obj.optJSONArray("declaredDependencies")),
                            riskLevel = RiskLevel.valueOf(obj.getString("riskLevel")),
                            validationStatus = obj.getString("validationStatus"),
                            validationNotes = obj.optString("validationNotes", ""),
                            ownerApprovalStatus = obj.getString("ownerApprovalStatus"),
                            executionStatus = ChangeLifecycleStatus.valueOf(obj.getString("executionStatus")),
                            rollbackVersion = obj.optString("rollbackVersion", "").ifBlank { null },
                            rollbackSnapshotJson = obj.optString("rollbackSnapshotJson", "").ifBlank { null },
                            aiConfidence = if (obj.has("aiConfidence") && !obj.isNull("aiConfidence")) {
                                obj.getDouble("aiConfidence").toFloat()
                            } else null,
                            createdAt = obj.getLong("createdAt"),
                            updatedAt = obj.getLong("updatedAt"),
                            auditReferenceId = obj.optString("auditReferenceId", "").ifBlank { null }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun saveChangeRequestsToDb(requests: List<CoreChangeRequest>) {
        val bounded = requests.take(MAX_STORED_REQUESTS)
        val arr = JSONArray()
        for (r in bounded) {
            arr.put(JSONObject().apply {
                put("requestId", r.requestId)
                put("targetComponentId", r.targetComponentId)
                put("targetComponentName", r.targetComponentName)
                put("classification", r.classification.name)
                put("currentVersion", r.currentVersion)
                put("proposedVersion", r.proposedVersion)
                put("proposedConfigJson", r.proposedConfigJson)
                put("reason", r.reason)
                put("source", r.source.name)
                put("requiredPermissions", JSONArray(r.requiredPermissions))
                put("declaredDependencies", JSONArray(r.declaredDependencies))
                put("riskLevel", r.riskLevel.name)
                put("validationStatus", r.validationStatus)
                put("validationNotes", r.validationNotes)
                put("ownerApprovalStatus", r.ownerApprovalStatus)
                put("executionStatus", r.executionStatus.name)
                put("rollbackVersion", r.rollbackVersion ?: "")
                put("rollbackSnapshotJson", r.rollbackSnapshotJson ?: "")
                if (r.aiConfidence != null) put("aiConfidence", r.aiConfidence.toDouble()) else put("aiConfidence", JSONObject.NULL)
                put("createdAt", r.createdAt)
                put("updatedAt", r.updatedAt)
                put("auditReferenceId", r.auditReferenceId ?: "")
            })
        }
        database.appPreferenceDao().upsertPreference(
            AppPreferenceEntity(
                prefKey = PREF_KEY_REQUESTS,
                prefValue = arr.toString(),
                valueType = "JSON",
                scope = "SECURITY",
                isExportable = false,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun loadEmergencyStopFromDb(): EmergencyStopState {
        val raw = database.appPreferenceDao().getPreference(PREF_KEY_EMERGENCY_STOP)?.prefValue
            ?: return EmergencyStopState()
        return runCatching {
            val obj = JSONObject(raw)
            EmergencyStopState(
                isEngaged = obj.optBoolean("isEngaged", false),
                engagedAt = if (obj.has("engagedAt") && !obj.isNull("engagedAt")) obj.getLong("engagedAt") else null,
                reason = obj.optString("reason", "").ifBlank { null },
                engagedBy = obj.optString("engagedBy", "").ifBlank { null }
            )
        }.getOrDefault(EmergencyStopState())
    }

    private suspend fun saveEmergencyStopToDb(state: EmergencyStopState) {
        val obj = JSONObject().apply {
            put("isEngaged", state.isEngaged)
            if (state.engagedAt != null) put("engagedAt", state.engagedAt) else put("engagedAt", JSONObject.NULL)
            put("reason", state.reason ?: "")
            put("engagedBy", state.engagedBy ?: "")
        }
        database.appPreferenceDao().upsertPreference(
            AppPreferenceEntity(
                prefKey = PREF_KEY_EMERGENCY_STOP,
                prefValue = obj.toString(),
                valueType = "JSON",
                scope = "SECURITY",
                isExportable = false,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun recordAudit(
        action: String,
        status: String,
        details: String,
        operatingMode: String
    ): String {
        val id = UUID.randomUUID().toString()
        database.securityDao().insertAuditLog(
            SecurityAuditEntity(
                id = id,
                timestamp = System.currentTimeMillis(),
                action = action,
                operatingMode = operatingMode,
                status = status,
                details = details,
                category = "CORE_GOVERNANCE"
            )
        )
        return id
    }

    private fun jsonArrayToStringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optString(i)
                if (item.isNotBlank()) add(item)
            }
        }
    }

    companion object {
        const val PREF_KEY_MANIFESTS = "core_governance_manifests_v1"
        const val PREF_KEY_REQUESTS = "core_change_requests_v1"
        const val PREF_KEY_EMERGENCY_STOP = "core_emergency_stop_v1"

        private const val MAX_CONFIG_BYTES = 32_768
        private const val MAX_STORED_REQUESTS = 100
        private val SEMVER_REGEX = Regex("""^\d+\.\d+\.\d+$""")

        private val FORBIDDEN_SECURITY_BYPASS_KEYS = setOf(
            "disable_permission_gate",
            "bypass_ask_mode",
            "disable_audit_logging",
            "disable_integrity_check",
            "allow_self_approval",
            "bypass_autonomy",
            "disable_ssrf_guard",
            "override_hard_core",
            "disable_emergency_stop",
            "skip_owner_approval",
            "hard_core_override"
        )
    }
}
