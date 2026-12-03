package com.worklyindia.aivoice

/**
 * Explicit allow-list for reusable JARVIS capabilities.
 *
 * A registered skill is metadata plus a caller-owned executor. Registration never
 * grants Android permissions and this registry never executes arbitrary code.
 */
enum class JarvisSkillRisk { READ_ONLY, REVERSIBLE, SENSITIVE, IRREVERSIBLE }

interface JarvisSkillCatalog {
    fun find(id: String): JarvisSkillDescriptor?
    fun list(): List<JarvisSkillDescriptor>
    fun allowed(id: String, grantedCapabilities: Set<String>): Boolean
}

data class JarvisSkillDescriptor(
    val id: String,
    val version: Int,
    val description: String,
    val requiredCapabilities: Set<String> = emptySet(),
    val risk: JarvisSkillRisk = JarvisSkillRisk.READ_ONLY,
    val requiresConfirmation: Boolean = risk == JarvisSkillRisk.SENSITIVE || risk == JarvisSkillRisk.IRREVERSIBLE
) {
    init {
        require(id.matches(Regex("[a-z][a-z0-9_.-]{1,63}"))) { "Invalid skill id." }
        require(version > 0) { "Skill version must be positive." }
        require(description.isNotBlank() && description.length <= 500) { "Skill description is required and must be <= 500 characters." }
        require(requiredCapabilities.all { it.matches(Regex("[a-z][a-z0-9_.-]{1,63}")) }) { "Invalid capability identifier." }
    }
}

class JarvisSkillRegistry : JarvisSkillCatalog {
    private val skills = linkedMapOf<String, JarvisSkillDescriptor>()

    @Synchronized
    fun register(skill: JarvisSkillDescriptor) {
        require(skill.id !in skills) { "Skill already registered: ${skill.id}" }
        skills[skill.id] = skill
    }

    @Synchronized
    fun replace(skill: JarvisSkillDescriptor) {
        val current = skills[skill.id] ?: error("Cannot replace an unknown skill: ${skill.id}")
        require(skill.version >= current.version) { "Skill version cannot move backwards." }
        skills[skill.id] = skill
    }

    @Synchronized
    override fun find(id: String): JarvisSkillDescriptor? = skills[id]

    @Synchronized
    override fun list(): List<JarvisSkillDescriptor> = skills.values.toList()

    @Synchronized
    override fun allowed(id: String, grantedCapabilities: Set<String>): Boolean {
        val skill = skills[id] ?: return false
        return grantedCapabilities.containsAll(skill.requiredCapabilities)
    }
}
