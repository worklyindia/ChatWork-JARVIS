package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class JarvisProviderInferenceEngineTest {
    @Test fun geminiModelPickerOnlyAcceptsGenerateContentModels() {
        assertTrue(supportsGeminiGenerateContent(JSONObject().put("supportedGenerationMethods", JSONArray().put("generateContent").put("countTokens"))))
        assertFalse(supportsGeminiGenerateContent(JSONObject().put("supportedGenerationMethods", JSONArray().put("embedContent"))))
        assertFalse(supportsGeminiGenerateContent(JSONObject()))
    }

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

    @Test fun modernCompletionTokenFieldIsSelectedOnlyForProvidersThatDocumentIt() {
        assertTrue(usesMaxCompletionTokens("openai"))
        assertTrue(usesMaxCompletionTokens("groq"))
        assertFalse(usesMaxCompletionTokens("cloudflare"))
        assertFalse(usesMaxCompletionTokens("cohere"))
        assertFalse(usesMaxCompletionTokens("anthropic"))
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

    @Test fun openAiCompatibleParserReadsTextPartArrays() {
        val json = JSONObject().put("choices", JSONArray().put(
            JSONObject().put("finish_reason", "stop").put("message",
                JSONObject().put("content", JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "First"))
                    .put(JSONObject().put("type", "text").put("text", "Second"))
                )
            )
        ))
        assertEquals("First\nSecond", extractJarvisProviderText(JarvisProviderProtocol.OPENAI_COMPATIBLE, json))
    }

    @Test fun openAiCompatibleEmptyToolCallResponseExplainsTheActualProblem() {
        val json = JSONObject().put("choices", JSONArray().put(
            JSONObject().put("finish_reason", "tool_calls").put("message",
                JSONObject().put("content", JSONObject.NULL)
                    .put("tool_calls", JSONArray().put(JSONObject().put("id", "call_1")))
            )
        ))
        assertEquals("", extractJarvisProviderText(JarvisProviderProtocol.OPENAI_COMPATIBLE, json))
        assertTrue(describeEmptyProviderResponse(JarvisProviderProtocol.OPENAI_COMPATIBLE, json)
            .contains("tool calls without text"))
    }

    @Test fun geminiSafetyBlockIsNotReportedAsGenericEmptyResponse() {
        val json = JSONObject().put("promptFeedback", JSONObject().put("blockReason", "SAFETY"))
        assertTrue(describeEmptyProviderResponse(JarvisProviderProtocol.GEMINI, json)
            .contains("prompt blocked (SAFETY)"))
    }

    @Test fun missingOpenAiChoicesProducesEndpointDiagnostic() {
        val json = JSONObject().put("choices", JSONArray())
        assertTrue(describeEmptyProviderResponse(JarvisProviderProtocol.OPENAI_COMPATIBLE, json)
            .contains("no choices"))
    }

    @Test fun nullRefusalFieldIsNotReportedAsLiteralNullRefusal() {
        val json = JSONObject().put("choices", JSONArray().put(
            JSONObject().put("message", JSONObject()
                .put("content", JSONObject.NULL)
                .put("refusal", JSONObject.NULL))
        ))
        val diagnostic = describeEmptyProviderResponse(JarvisProviderProtocol.OPENAI_COMPATIBLE, json)
        assertFalse(diagnostic.contains("Provider refused the request: null"))
        assertTrue(diagnostic.contains("no usable message.content"))
    }

    @Test fun actualProviderRefusalIsReported() {
        val json = JSONObject().put("choices", JSONArray().put(
            JSONObject().put("message", JSONObject()
                .put("content", JSONObject.NULL)
                .put("refusal", "Request not allowed"))
        ))
        assertTrue(describeEmptyProviderResponse(JarvisProviderProtocol.OPENAI_COMPATIBLE, json)
            .contains("Request not allowed"))
    }

    @Test fun reasoningOnlyGroqStyleResponseIsDetectedWithoutLeakingReasoning() {
        val json = JSONObject().put("choices", JSONArray().put(
            JSONObject().put("message", JSONObject()
                .put("content", JSONObject.NULL)
                .put("reasoning", "private reasoning"))
        ))
        assertEquals("", extractJarvisProviderText(JarvisProviderProtocol.OPENAI_COMPATIBLE, json))
        val diagnostic = describeEmptyProviderResponse(JarvisProviderProtocol.OPENAI_COMPATIBLE, json)
        assertTrue(diagnostic.contains("reasoning but no final text"))
        assertFalse(diagnostic.contains("private reasoning"))
    }

    @Test fun jsonNullFieldsStayEmptyInsteadOfBecomingTheWordNull() {
        val json=JSONObject().put("message",JSONObject.NULL).put("code",429)
        assertEquals("",jsonScalarString(json,"message"))
        assertEquals("429",jsonScalarString(json,"code"))
        assertEquals("",jsonScalarString(json,"missing"))
    }
}
