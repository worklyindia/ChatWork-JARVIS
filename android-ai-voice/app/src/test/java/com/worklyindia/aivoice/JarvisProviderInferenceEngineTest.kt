package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Test

class JarvisProviderInferenceEngineTest {
    @Test fun codingPlannerOutputBudgetIsCappedWithoutExpandingSmallBudgets() {
        assertEquals(700, resolveCodingPlannerOutputBudget(1_600))
        assertEquals(480, resolveCodingPlannerOutputBudget(480))
        assertEquals(1, resolveCodingPlannerOutputBudget(0))
    }

    @Test fun geminiUsesItsNativeGenerateContentProtocol() {
        assertEquals(JarvisProviderProtocol.GEMINI, resolveJarvisProviderProtocol("gemini"))
    }

    @Test fun anthropicUsesItsMessagesProtocol() {
        assertEquals(JarvisProviderProtocol.ANTHROPIC, resolveJarvisProviderProtocol("anthropic"))
    }

    @Test fun groqAndCloudflareUseOpenAiCompatibleProtocol() {
        assertEquals(JarvisProviderProtocol.OPENAI_COMPATIBLE, resolveJarvisProviderProtocol("openai"))
        assertEquals(JarvisProviderProtocol.OPENAI_COMPATIBLE, resolveJarvisProviderProtocol("cloudflare"))
        assertEquals(JarvisProviderProtocol.OPENAI_COMPATIBLE, resolveJarvisProviderProtocol("groq"))
        assertEquals(JarvisProviderProtocol.OPENAI_COMPATIBLE, resolveJarvisProviderProtocol("custom"))
    }

    @Test fun protocolResolutionIsCaseInsensitive() {
        assertEquals(JarvisProviderProtocol.GEMINI, resolveJarvisProviderProtocol("GeMiNi"))
        assertEquals(JarvisProviderProtocol.ANTHROPIC, resolveJarvisProviderProtocol("ANTHROPIC"))
    }

    @Test fun visualAnalysisAlwaysRequiresOnDeviceInference() {
        assertEquals(
            true,
            requiresLocalOnlyInference(JarvisAdvancedCorePolicy.TaskClass.VISUAL_ANALYSIS, false)
        )
        assertEquals(
            true,
            requiresLocalOnlyInference(JarvisAdvancedCorePolicy.TaskClass.CONVERSATION, true)
        )
        assertEquals(
            false,
            requiresLocalOnlyInference(JarvisAdvancedCorePolicy.TaskClass.CONVERSATION, false)
        )
    }
}
