package com.example.ai.skills

import java.util.Locale

data class SkillActivationContext(
    val userQuery: String,
    val interactionMode: String = "SEARCH",
    val hasMemories: Boolean = false,
    val hasKnowledge: Boolean = false
)

sealed interface SkillActivationCondition {
    fun matches(context: SkillActivationContext): Boolean

    data object Always : SkillActivationCondition {
        override fun matches(context: SkillActivationContext): Boolean = true
    }

    data class KeywordsAny(val keywords: Set<String>) : SkillActivationCondition {
        override fun matches(context: SkillActivationContext): Boolean {
            if (keywords.isEmpty()) return false
            val lower = context.userQuery.lowercase(Locale.ROOT)
            return keywords.any { kw -> lower.contains(kw.lowercase(Locale.ROOT)) }
        }
    }

    data class InteractionModes(val modes: Set<String>) : SkillActivationCondition {
        override fun matches(context: SkillActivationContext): Boolean {
            return modes.any { it.equals(context.interactionMode, ignoreCase = true) }
        }
    }
}

/**
 * Compact ATLAS Skill abstraction separated cleanly from model weights, long-term memory, and tools.
 * Holds small, focused behavioral directives and optional prompt guidance without inflating small-LLM context.
 */
data class AtlasSkill(
    val id: String,
    val name: String,
    val description: String,
    val systemInstructions: String,
    val examplePrompts: List<String> = emptyList(),
    val taskKnowledge: List<String> = emptyList(),
    val activationCondition: SkillActivationCondition = SkillActivationCondition.Always
)

class AtlasSkillRegistry(
    val skills: List<AtlasSkill> = defaultSkills()
) {
    fun selectActiveSkills(
        context: SkillActivationContext,
        maxSkills: Int = 2
    ): List<AtlasSkill> {
        return skills
            .filter { it.activationCondition.matches(context) }
            .take(maxSkills.coerceAtLeast(1))
    }

    fun formatSkillDirectives(
        activeSkills: List<AtlasSkill>,
        maxTotalChars: Int = DEFAULT_MAX_SKILL_CHARS
    ): String {
        if (activeSkills.isEmpty()) return ""
        val sb = StringBuilder()
        for (skill in activeSkills) {
            val block = buildString {
                append(skill.systemInstructions.trim())
                if (skill.taskKnowledge.isNotEmpty()) {
                    append("\nNote: ")
                    append(skill.taskKnowledge.take(2).joinToString(" "))
                }
            }.trim()
            if (block.isBlank()) continue
            val candidate = if (sb.isEmpty()) block else "${sb}\n$block"
            if (candidate.length <= maxTotalChars) {
                sb.clear()
                sb.append(candidate)
            } else if (sb.isEmpty()) {
                sb.append(block.take(maxTotalChars))
                break
            } else {
                break
            }
        }
        return sb.toString()
    }

    companion object {
        const val GENERAL_CONVERSATION_SKILL_ID = "atlas_general_conversation"
        const val SIMPLIFY_AND_EXPLAIN_SKILL_ID = "atlas_plain_explanation"
        const val DEFAULT_MAX_SKILL_CHARS = 700

        fun defaultSkills(): List<AtlasSkill> = listOf(
            AtlasSkill(
                id = GENERAL_CONVERSATION_SKILL_ID,
                name = "ATLAS General Conversation",
                description = "Core on-device conversational guidance: concise, factual, honest, and adaptive without fabricated tool claims.",
                systemInstructions = "Answer clearly, directly, and factually. Keep greetings short and natural. If you are uncertain about a fact, say so honestly instead of guessing. Never claim web searches or tool actions that were not provided.",
                examplePrompts = listOf(
                    "Hi ATLAS.",
                    "What is ATLAS?",
                    "What is 25 multiplied by 16?"
                ),
                taskKnowledge = listOf(
                    "ATLAS runs locally on the user's device with owner-controlled privacy and persistent local memory."
                ),
                activationCondition = SkillActivationCondition.Always
            ),
            AtlasSkill(
                id = SIMPLIFY_AND_EXPLAIN_SKILL_ID,
                name = "Clear Concept Simplification",
                description = "Guides plain-language technical explanations and beginner-friendly rephrasing on follow-up turns.",
                systemInstructions = "Give the core principle first in plain language, then 2-4 brief points. Avoid unnecessary jargon when the user asks for simpler words.",
                examplePrompts = listOf(
                    "Explain the basic working principle of a BLDC motor.",
                    "Explain that in simpler words."
                ),
                activationCondition = SkillActivationCondition.KeywordsAny(
                    setOf("explain", "principle", "simpler", "simply", "how does", "what is", "break down", "beginner")
                )
            )
        )

        fun default(): AtlasSkillRegistry = AtlasSkillRegistry(defaultSkills())
    }
}
