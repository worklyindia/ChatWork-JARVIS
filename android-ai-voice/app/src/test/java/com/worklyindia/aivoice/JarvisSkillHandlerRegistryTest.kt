package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisSkillHandlerRegistryTest {
    @Test fun unboundSkillCannotExecuteAndBoundSkillMustVerify() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("media.youtube_search", 1, "Search YouTube", setOf("media.search")))
        val handlers = JarvisSkillHandlerRegistry(registry, { setOf("media.search") },
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = true })
        val descriptor = registry.find("media.youtube_search")!!
        assertFalse(handlers.hasCapabilities(descriptor))
        handlers.bind("media.youtube_search", object : JarvisSkillHandlerRegistry.Handler {
            override fun execute(input: String, idempotencyKey: String) =
                JarvisSkillHandlerRegistry.Execution(true, "Search intent launched")
            override fun verify(input: String, execution: JarvisSkillHandlerRegistry.Execution) =
                JarvisSkillHandlerRegistry.Evidence(true, "YouTube search results screen observed")
        })
        assertTrue(handlers.hasCapabilities(descriptor))
        val result = handlers.execute(descriptor, "AI assistant", "yt-1")
        assertTrue(result.accepted)
        assertTrue(handlers.verify(descriptor, "AI assistant", result).verified)
    }

    @Test fun missingCapabilityBlocksSkill() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("phone.open_app", 1, "Open app", setOf("apps.launch")))
        val handlers = JarvisSkillHandlerRegistry(registry, { emptySet() },
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = false })
        handlers.bind("phone.open_app", object : JarvisSkillHandlerRegistry.Handler {
            override fun execute(input: String, idempotencyKey: String) = error("must not execute")
            override fun verify(input: String, execution: JarvisSkillHandlerRegistry.Execution) = error("must not verify")
        })
        assertFalse(handlers.hasCapabilities(registry.find("phone.open_app")!!))
    }
}
