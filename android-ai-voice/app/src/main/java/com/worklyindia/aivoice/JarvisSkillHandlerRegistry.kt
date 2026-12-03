package com.worklyindia.aivoice

/**
 * Production adapter point for reusable skills. Each feature module must explicitly
 * bind its own implementation; unbound skills are unavailable rather than guessed.
 */
class JarvisSkillHandlerRegistry(
    private val registry: JarvisSkillCatalog,
    private val grantedCapabilities: () -> Set<String>,
    private val confirmationGate: JarvisConfirmationGate
) : JarvisSkillExecutor {
    data class Execution(
        val accepted: Boolean,
        val detail: String,
        val sideEffectMayHaveOccurred: Boolean = false
    )

    data class Evidence(val verified: Boolean, val detail: String)

    interface Handler {
        fun execute(input: String, idempotencyKey: String): Execution
        fun verify(input: String, execution: Execution): Evidence
    }

    private val handlers = linkedMapOf<String, Handler>()

    @Synchronized
    fun bind(skillId: String, handler: Handler) {
        require(registry.find(skillId) != null) { "Register the skill descriptor before binding its handler." }
        require(skillId !in handlers) { "A handler is already bound for $skillId." }
        handlers[skillId] = handler
    }

    @Synchronized
    fun isBound(skillId: String): Boolean = handlers.containsKey(skillId)

    override fun hasCapabilities(skill: JarvisSkillDescriptor): Boolean =
        registry.allowed(skill.id, grantedCapabilities()) && synchronized(this) { handlers.containsKey(skill.id) }

    override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult {
        require(hasCapabilities(skill)) { "Skill is not bound or required capability is missing." }
        val handler = synchronized(this) { handlers[skill.id] } ?: error("Skill handler disappeared.")
        val result = handler.execute(input, idempotencyKey)
        return JarvisActionResult(result.accepted, result.detail.take(800), result.sideEffectMayHaveOccurred)
    }

    override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult): JarvisVerification {
        val handler = synchronized(this) { handlers[skill.id] } ?: error("Skill handler is not bound.")
        val execution = Execution(result.accepted, result.detail, result.sideEffectMayHaveOccurred)
        val evidence = handler.verify(input, execution)
        return JarvisVerification(evidence.verified, evidence.detail.take(800))
    }

    fun isConfirmed(action: JarvisPlannedAction): Boolean = confirmationGate.isConfirmed(action)
}
