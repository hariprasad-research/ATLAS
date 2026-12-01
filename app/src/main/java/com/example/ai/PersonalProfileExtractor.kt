package com.example.ai

import com.example.data.local.entities.AttachmentEntity
import com.example.data.local.entities.ConversationEntity
import com.example.data.local.entities.KnowledgeEntity
import com.example.data.local.entities.MemoryEntity
import com.example.data.local.entities.ResearchEntity
import java.util.Locale
import java.util.UUID

enum class ProfileProvenance(val label: String) {
    CONFIRMED("Confirmed"),
    USER_STATED_PREFERENCE("User-stated preference"),
    INFERRED_PATTERN("Inferred pattern"),
    UNKNOWN("Unknown")
}

enum class ProfileSectionType(val title: String, val subtitle: String) {
    IDENTITY(
        "1. Personal & Professional Identity",
        "Confirmed bio, roles, locations, and background"
    ),
    SKILLS(
        "2. Skills & Expertise",
        "Technical capabilities, domains, and strengths"
    ),
    INTERESTS(
        "3. Interests & Passions",
        "Topics, hobbies, and recurring curiosities"
    ),
    PROJECTS(
        "4. Projects & Activities",
        "Active builds, research initiatives, and ongoing work"
    ),
    GOALS(
        "5. Goals & Vision",
        "Stated objectives, milestones, and long-term direction"
    ),
    PREFERENCES(
        "6. Preferences & Working Style",
        "Communication preferences, workflow habits, and tool defaults"
    ),
    TIMELINE(
        "7. Knowledge Timeline",
        "Chronological trace of confirmed memories, knowledge, and research"
    )
}

data class ProfileFactItem(
    val id: String,
    val title: String,
    val detail: String,
    val provenance: ProfileProvenance,
    val sourceType: String,
    val sourceId: String,
    val sourceSummary: String,
    val timestamp: Long
)

data class ProfileSection(
    val type: ProfileSectionType,
    val items: List<ProfileFactItem>
)

data class PersonalProfileSnapshot(
    val sections: List<ProfileSection>,
    val confirmedCount: Int,
    val preferenceCount: Int,
    val inferredCount: Int,
    val totalSourcesInspected: Int
)

data class ProfileUpdateProposal(
    val id: String = UUID.randomUUID().toString(),
    val category: String,
    val key: String,
    val content: String,
    val sectionLabel: String,
    val reason: String
)

object PersonalProfileExtractor {

    fun buildProfile(
        memories: List<MemoryEntity>,
        knowledge: List<KnowledgeEntity>,
        research: List<ResearchEntity>,
        conversations: List<ConversationEntity>,
        attachments: List<AttachmentEntity> = emptyList()
    ): PersonalProfileSnapshot {
        val identityItems = mutableListOf<ProfileFactItem>()
        val skillItems = mutableListOf<ProfileFactItem>()
        val interestItems = mutableListOf<ProfileFactItem>()
        val projectItems = mutableListOf<ProfileFactItem>()
        val goalItems = mutableListOf<ProfileFactItem>()
        val preferenceItems = mutableListOf<ProfileFactItem>()
        val timelineItems = mutableListOf<ProfileFactItem>()

        for (mem in memories.sortedByDescending { it.updatedAt }) {
            val provenance = classifyMemoryProvenance(mem)
            val text = "${mem.key} ${mem.content}".lowercase(Locale.ROOT)
            val item = ProfileFactItem(
                id = "mem_${mem.id}",
                title = formatKeyTitle(mem.key),
                detail = mem.content,
                provenance = provenance,
                sourceType = "PERSONAL_MEMORY",
                sourceId = mem.id,
                sourceSummary = "Category: ${mem.category} | Mode: ${mem.sourceMode} | Importance: ${mem.importance}/5",
                timestamp = mem.updatedAt
            )

            when {
                mem.category.equals("PREFERENCE", ignoreCase = true) ||
                    containsAny(text, listOf("prefer", "favorite", "style", "dark mode", "tone", "workflow")) -> {
                    preferenceItems.add(item)
                }
                mem.category.equals("PROJECT", ignoreCase = true) ||
                    containsAny(text, listOf("project", "building", "app", "atlas", "mouse", "repo", "working on")) -> {
                    projectItems.add(item)
                }
                containsAny(text, listOf("goal", "vision", "plan", "aim", "target", "want to achieve", "roadmap")) -> {
                    goalItems.add(item)
                }
                containsAny(text, listOf("skill", "kotlin", "python", "java", "engineer", "developer", "design", "architecture", "expertise")) -> {
                    skillItems.add(item)
                }
                containsAny(text, listOf("interest", "passion", "hobby", "love", "music", "reading", "ai", "science")) -> {
                    interestItems.add(item)
                }
                else -> {
                    identityItems.add(item)
                }
            }

            timelineItems.add(
                item.copy(
                    id = "tl_mem_${mem.id}",
                    title = "Memory Recorded: ${formatKeyTitle(mem.key)}"
                )
            )
        }

        // Incorporate user-imported or non-system knowledge items cleanly
        for (k in knowledge.sortedByDescending { it.createdAt }) {
            val isUserImported = !k.sourceUri.isNullOrBlank() || !k.tags.contains("core", ignoreCase = true)
            if (isUserImported) {
                val targetList = if (k.category.equals("PROJECT", ignoreCase = true)) projectItems else interestItems
                targetList.add(
                    ProfileFactItem(
                        id = "kn_${k.id}",
                        title = k.title,
                        detail = k.content.take(220),
                        provenance = ProfileProvenance.INFERRED_PATTERN,
                        sourceType = "KNOWLEDGE_BASE",
                        sourceId = k.id,
                        sourceSummary = "Category: ${k.category}" + (k.sourceUri?.let { " | Source: $it" } ?: ""),
                        timestamp = k.createdAt
                    )
                )
            }
            timelineItems.add(
                ProfileFactItem(
                    id = "tl_kn_${k.id}",
                    title = "Knowledge Entry: ${k.title}",
                    detail = k.category + (k.sourceUri?.let { " ($it)" } ?: ""),
                    provenance = if (k.isVerified) ProfileProvenance.CONFIRMED else ProfileProvenance.INFERRED_PATTERN,
                    sourceType = "KNOWLEDGE_BASE",
                    sourceId = k.id,
                    sourceSummary = "Tags: ${k.tags.ifBlank { "none" }}",
                    timestamp = k.createdAt
                )
            )
        }

        for (r in research.sortedByDescending { it.researchTimestamp }) {
            interestItems.add(
                ProfileFactItem(
                    id = "res_${r.id}",
                    title = "Researched Topic: ${r.question.take(80)}",
                    detail = r.answer.take(200),
                    provenance = ProfileProvenance.INFERRED_PATTERN,
                    sourceType = "INDEPENDENT_RESEARCH",
                    sourceId = r.id,
                    sourceSummary = "Status: ${r.verificationStatus} | Publisher: ${r.publisher}",
                    timestamp = r.researchTimestamp
                )
            )
            timelineItems.add(
                ProfileFactItem(
                    id = "tl_res_${r.id}",
                    title = "Research Query: ${r.question.take(70)}",
                    detail = "Verification: ${r.verificationStatus} (${(r.confidence * 100).toInt()}%)",
                    provenance = if (r.verificationStatus == "VERIFIED") ProfileProvenance.CONFIRMED else ProfileProvenance.INFERRED_PATTERN,
                    sourceType = "INDEPENDENT_RESEARCH",
                    sourceId = r.id,
                    sourceSummary = r.publisher,
                    timestamp = r.researchTimestamp
                )
            )
        }

        for (conv in conversations.sortedByDescending { it.updatedAt }.take(10)) {
            if (!conv.isArchived) {
                timelineItems.add(
                    ProfileFactItem(
                        id = "tl_conv_${conv.id}",
                        title = "Session: ${conv.title}",
                        detail = "Active interaction mode: ${conv.activeMode}",
                        provenance = ProfileProvenance.INFERRED_PATTERN,
                        sourceType = "CONVERSATION",
                        sourceId = conv.id,
                        sourceSummary = "Mode: ${conv.activeMode}",
                        timestamp = conv.updatedAt
                    )
                )
            }
        }

        for (att in attachments.sortedByDescending { it.createdAt }.take(8)) {
            timelineItems.add(
                ProfileFactItem(
                    id = "tl_att_${att.id}",
                    title = "File Indexed: ${att.fileName}",
                    detail = "${att.mediaCategory} (${att.sizeBytes / 1024} KB)",
                    provenance = ProfileProvenance.CONFIRMED,
                    sourceType = "ATTACHMENT",
                    sourceId = att.id,
                    sourceSummary = "Owner: ${att.ownerType} | SHA-256: ${att.sha256.take(12)}...",
                    timestamp = att.createdAt
                )
            )
        }

        val sortedTimeline = timelineItems.sortedByDescending { it.timestamp }.take(25)

        val sections = listOf(
            buildSection(ProfileSectionType.IDENTITY, identityItems),
            buildSection(ProfileSectionType.SKILLS, skillItems),
            buildSection(ProfileSectionType.INTERESTS, interestItems),
            buildSection(ProfileSectionType.PROJECTS, projectItems),
            buildSection(ProfileSectionType.GOALS, goalItems),
            buildSection(ProfileSectionType.PREFERENCES, preferenceItems),
            buildSection(ProfileSectionType.TIMELINE, sortedTimeline)
        )

        val allNonUnknown = sections
            .filter { it.type != ProfileSectionType.TIMELINE }
            .flatMap { it.items }
            .filter { it.provenance != ProfileProvenance.UNKNOWN }

        return PersonalProfileSnapshot(
            sections = sections,
            confirmedCount = allNonUnknown.count { it.provenance == ProfileProvenance.CONFIRMED },
            preferenceCount = allNonUnknown.count { it.provenance == ProfileProvenance.USER_STATED_PREFERENCE },
            inferredCount = allNonUnknown.count { it.provenance == ProfileProvenance.INFERRED_PATTERN },
            totalSourcesInspected = memories.size + knowledge.size + research.size + conversations.size + attachments.size
        )
    }

    private fun buildSection(type: ProfileSectionType, items: List<ProfileFactItem>): ProfileSection {
        val finalItems = if (items.isEmpty()) {
            listOf(
                ProfileFactItem(
                    id = "unknown_${type.name}",
                    title = "Unknown — No Verified Data Yet",
                    detail = "ATLAS has not recorded verified ${type.title.substringAfter(". ").lowercase(Locale.ROOT)} entries yet. Mention details in Chat / Terminal and confirm to store them.",
                    provenance = ProfileProvenance.UNKNOWN,
                    sourceType = "NONE",
                    sourceId = "none",
                    sourceSummary = "No fabricated profile assumptions.",
                    timestamp = 0L
                )
            )
        } else {
            items
        }
        return ProfileSection(type = type, items = finalItems)
    }

    private fun classifyMemoryProvenance(mem: MemoryEntity): ProfileProvenance {
        if (mem.category.equals("PREFERENCE", ignoreCase = true)) {
            return ProfileProvenance.USER_STATED_PREFERENCE
        }
        return if (mem.importance >= 4 || mem.category.equals("PERSONAL_FACT", ignoreCase = true) || mem.category.equals("CORRECTION", ignoreCase = true)) {
            ProfileProvenance.CONFIRMED
        } else {
            ProfileProvenance.INFERRED_PATTERN
        }
    }

    /**
     * Detects conversational statements where the owner shares personal identity, skills, preferences,
     * projects, or goals so ChatScreen can ask confirmation before mutating the Personal Knowledge Profile.
     */
    fun detectProfileProposal(userText: String): ProfileUpdateProposal? {
        val trimmed = userText.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (trimmed.length < 10 || lower.endsWith("?")) return null
        if (lower.startsWith("remember that ") || lower.startsWith("remember: ") || lower.startsWith("forget ")) return null

        val matchSpec: Triple<String, String, String>? = when {
            lower.startsWith("my name is ") || lower.startsWith("i am a ") || lower.startsWith("i'm a ") || lower.startsWith("i work as ") ->
                Triple("PERSONAL_FACT", "1. Personal & Professional Identity", "identity_note")
            lower.startsWith("i prefer ") || lower.startsWith("my favorite ") || lower.startsWith("i like my ") ->
                Triple("PREFERENCE", "6. Preferences & Working Style", "working_preference")
            lower.startsWith("i am working on ") || lower.startsWith("i'm working on ") || lower.startsWith("my project is ") || lower.startsWith("i am building ") ->
                Triple("PROJECT", "4. Projects & Activities", "active_project")
            lower.startsWith("my goal is ") || lower.startsWith("i want to achieve ") || lower.startsWith("my vision is ") ->
                Triple("PERSONAL_FACT", "5. Goals & Vision", "stated_goal")
            lower.startsWith("my skills include ") || lower.startsWith("i specialize in ") || lower.startsWith("i know ") ->
                Triple("PERSONAL_FACT", "2. Skills & Expertise", "skill_profile")
            lower.startsWith("update my profile") || lower.startsWith("profile:") ->
                Triple("PERSONAL_FACT", "1. Personal & Professional Identity", "profile_update")
            else -> null
        }

        val (category, sectionLabel, baseKey) = matchSpec ?: return null
        val slug = trimmed.take(28)
            .replace(Regex("[^a-zA-Z0-9 ]"), "")
            .trim()
            .replace(Regex("\\s+"), "_")
            .lowercase(Locale.ROOT)
            .ifBlank { baseKey }

        return ProfileUpdateProposal(
            category = category,
            key = slug,
            content = trimmed,
            sectionLabel = sectionLabel,
            reason = "Detected personal context statement in chat. Owner confirmation required before adding to your Personal Knowledge Profile."
        )
    }

    private fun formatKeyTitle(key: String): String {
        return key.replace("_", " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            }
            .ifBlank { "Personal Note" }
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean {
        return keywords.any { text.contains(it) }
    }
}
