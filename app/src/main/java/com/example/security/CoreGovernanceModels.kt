package com.example.security

import java.util.UUID

enum class CoreLayer(val label: String) {
    HARD_CORE("HARD CORE"),
    SOFT_CORE("SOFT CORE")
}

enum class RiskLevel(val label: String) {
    LOW("LOW"),
    MEDIUM("MEDIUM"),
    HIGH("HIGH"),
    CRITICAL("CRITICAL")
}

enum class RequestSource(val label: String) {
    OWNER_UI("Owner"),
    SOFT_CORE_MODULE("Soft Core Module"),
    EXTERNAL_TOOL("External Tool"),
    AI_PROPOSAL("AI Proposal"),
    SYSTEM_POLICY("System Policy")
}

enum class ChangeLifecycleStatus(val label: String) {
    PROPOSED("PROPOSED"),
    CLASSIFIED("CLASSIFIED"),
    VALIDATED("VALIDATED"),
    AWAITING_OWNER_APPROVAL("OWNER APPROVAL"),
    APPROVED("APPROVED"),
    APPLIED("APPLIED"),
    VERIFIED("VERIFIED"),
    REJECTED("REJECTED"),
    FAILED("FAILED"),
    ROLLED_BACK("ROLLED BACK")
}

enum class IntegrityStatus(val label: String) {
    VERIFIED("VERIFIED"),
    MODIFIED_BY_CHANGE("MODIFIED"),
    TAMPERED_OR_INVALID("INTEGRITY ALERT"),
    RECOVERED("RECOVERED")
}

data class CoreComponentManifest(
    val componentId: String,
    val name: String,
    val classification: CoreLayer,
    val domainCategory: String,
    val description: String,
    val currentVersion: String,
    val previousVersion: String? = null,
    val isEditable: Boolean,
    val declaredPermissions: List<String> = emptyList(),
    val declaredDependencies: List<String> = emptyList(),
    val configSnapshotJson: String = "{}",
    val rollbackSnapshotJson: String? = null,
    val configSha256: String = "",
    val hmacTag: String = "",
    val integrityStatus: IntegrityStatus = IntegrityStatus.VERIFIED,
    val lastVerifiedAt: Long = 0L,
    val lastAuditId: String? = null
) {
    fun hasRollbackAvailable(): Boolean =
        !previousVersion.isNullOrBlank() && !rollbackSnapshotJson.isNullOrBlank()
}

data class CoreChangeRequest(
    val requestId: String = UUID.randomUUID().toString(),
    val targetComponentId: String,
    val targetComponentName: String,
    val classification: CoreLayer,
    val currentVersion: String,
    val proposedVersion: String,
    val proposedConfigJson: String,
    val reason: String,
    val source: RequestSource,
    val requiredPermissions: List<String> = emptyList(),
    val declaredDependencies: List<String> = emptyList(),
    val riskLevel: RiskLevel,
    val validationStatus: String = "PENDING", // "PENDING", "PASSED", "FAILED"
    val validationNotes: String = "",
    val ownerApprovalStatus: String = "PENDING", // "PENDING", "REQUIRED", "APPROVED_BY_OWNER", "REJECTED_BY_OWNER", "BLOCKED"
    val executionStatus: ChangeLifecycleStatus = ChangeLifecycleStatus.PROPOSED,
    val rollbackVersion: String? = null,
    val rollbackSnapshotJson: String? = null,
    val aiConfidence: Float? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val auditReferenceId: String? = null
) {
    val isPending: Boolean
        get() = executionStatus in setOf(
            ChangeLifecycleStatus.PROPOSED,
            ChangeLifecycleStatus.CLASSIFIED,
            ChangeLifecycleStatus.VALIDATED,
            ChangeLifecycleStatus.AWAITING_OWNER_APPROVAL,
            ChangeLifecycleStatus.APPROVED
        )
}

data class EmergencyStopState(
    val isEngaged: Boolean = false,
    val engagedAt: Long? = null,
    val reason: String? = null,
    val engagedBy: String? = null
)

data class CoreGovernanceSnapshot(
    val manifests: List<CoreComponentManifest> = emptyList(),
    val changeRequests: List<CoreChangeRequest> = emptyList(),
    val emergencyStop: EmergencyStopState = EmergencyStopState(),
    val lastIntegrityCheckAt: Long = 0L,
    val integrityAlertMessage: String? = null
) {
    val hardCoreComponents: List<CoreComponentManifest>
        get() = manifests.filter { it.classification == CoreLayer.HARD_CORE }

    val softCoreComponents: List<CoreComponentManifest>
        get() = manifests.filter { it.classification == CoreLayer.SOFT_CORE }

    val pendingRequests: List<CoreChangeRequest>
        get() = changeRequests.filter { it.isPending }.sortedByDescending { it.updatedAt }

    val historyRequests: List<CoreChangeRequest>
        get() = changeRequests.filter { !it.isPending }.sortedByDescending { it.updatedAt }

    val hardCoreVerifiedCount: Int
        get() = hardCoreComponents.count {
            it.integrityStatus == IntegrityStatus.VERIFIED || it.integrityStatus == IntegrityStatus.RECOVERED
        }

    val softCoreVerifiedCount: Int
        get() = softCoreComponents.count {
            it.integrityStatus == IntegrityStatus.VERIFIED || it.integrityStatus == IntegrityStatus.RECOVERED
        }

    val hardCoreTamperedCount: Int
        get() = hardCoreComponents.count { it.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID }

    val softCoreTamperedCount: Int
        get() = softCoreComponents.count { it.integrityStatus == IntegrityStatus.TAMPERED_OR_INVALID }

    val recoverableCount: Int
        get() = manifests.count { it.hasRollbackAvailable() }
}

sealed class ChangeSubmissionOutcome {
    data class PendingApproval(val request: CoreChangeRequest) : ChangeSubmissionOutcome()
    data class Rejected(val request: CoreChangeRequest, val reason: String) : ChangeSubmissionOutcome()
}

sealed class ChangeApplyOutcome {
    data class Verified(val request: CoreChangeRequest, val manifest: CoreComponentManifest) : ChangeApplyOutcome()
    data class FailedAndRolledBack(val request: CoreChangeRequest, val manifest: CoreComponentManifest, val reason: String) : ChangeApplyOutcome()
    data class Rejected(val reason: String) : ChangeApplyOutcome()
}
