package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Test

class JarvisMeetingAgentRouterTest {
    private val agents = listOf(
        JarvisTeamMeetingEngine.Agent("research", "Research", "Facts", ""),
        JarvisTeamMeetingEngine.Agent("script", "Script", "Writing", ""),
        JarvisTeamMeetingEngine.Agent("voice", "Voice", "Delivery", ""),
        JarvisTeamMeetingEngine.Agent("visual", "Visual", "Visuals", ""),
        JarvisTeamMeetingEngine.Agent("editor", "Editor", "Editing", ""),
        JarvisTeamMeetingEngine.Agent("growth", "DM & Growth", "Distribution", "")
    )

    @Test fun videoEditingQuestionSelectsOnlyEditor() {
        assertEquals("editor", JarvisMeetingAgentRouter.select("Video ban gaya, video kaise banana hai?", agents).id)
    }

    @Test fun explicitResearchNameSelectsResearch() {
        assertEquals("research", JarvisMeetingAgentRouter.select("Research tum bolo, aajkal trending kya hai?", agents).id)
    }

    @Test fun trendingQuestionSelectsResearchWithoutExplicitName() {
        assertEquals("research", JarvisMeetingAgentRouter.select("Aaj kal trending kya chal raha hai?", agents).id)
    }

    @Test fun explicitEditorNameOverridesOtherTopicWords() {
        assertEquals("editor", JarvisMeetingAgentRouter.select("Editor, video ke liye kya karna hai?", agents).id)
    }

    @Test fun explicitResearchNameWinsEvenWhenVideoIsMentionedAsContext() {
        assertEquals("research", JarvisMeetingAgentRouter.select("Research, video category mein aajkal kya trend hai?", agents).id)
    }

    @Test fun fullMeetingUsesRepoOrderAndSkipsUnneededVoiceAndVisual() {
        assertEquals(
            listOf("research", "script", "growth", "editor"),
            JarvisMeetingWorkflow.stages("Create a reel about editing", agents).map { it.id }
        )
    }

    @Test fun fullMeetingIncludesVoiceForFacelessAiVoiceRequest() {
        assertEquals(
            listOf("research", "script", "voice", "growth", "editor"),
            JarvisMeetingWorkflow.stages("Make a faceless reel with AI voiceover", agents).map { it.id }
        )
    }

    @Test fun fullMeetingIncludesVisualWhenBrollIsRequested() {
        assertEquals(
            listOf("research", "script", "visual", "growth", "editor"),
            JarvisMeetingWorkflow.stages("Make a reel with B-roll visuals", agents).map { it.id }
        )
    }

    @Test fun fullMeetingRunsAllSixStagesWhenVoiceAndVisualAreNeeded() {
        assertEquals(
            listOf("research", "script", "voice", "visual", "growth", "editor"),
            JarvisMeetingWorkflow.stages("Make a faceless skit with AI voice and thumbnail visuals", agents).map { it.id }
        )
    }
}
