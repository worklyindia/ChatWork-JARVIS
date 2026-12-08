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
        JarvisTeamMeetingEngine.Agent("seo", "SEO", "Search metadata", ""),
        JarvisTeamMeetingEngine.Agent("posting_time", "Posting Time", "Audience timing", ""),
        JarvisTeamMeetingEngine.Agent("publishing", "Publishing", "Release checklist", ""),
        JarvisTeamMeetingEngine.Agent("growth", "DM & Growth", "Community", "")
    )

    @Test fun teamRosterQuestionRoutesToManager() {
        assertEquals(true, JarvisMeetingAgentRouter.isManagerRequest("Manager, team members kitne hain aur kaun kya kaam karta hai?"))
    }

    @Test fun specialistQuestionDoesNotRouteToManagerJustBecauseManagerIsMentioned() {
        assertEquals(false, JarvisMeetingAgentRouter.isManagerRequest("Manager, SEO keywords for this reel batao"))
        assertEquals("seo", JarvisMeetingAgentRouter.select("SEO keywords for this reel", agents).id)
    }

    @Test fun explicitSpecialistAddressWinsForSingleSpeaker() {
        assertEquals("research", JarvisMeetingAgentRouter.select("Research tum batao, video trends kya hain?", agents).id)
    }

    @Test fun videoEditingQuestionSelectsOnlyEditor() {
        assertEquals("editor", JarvisMeetingAgentRouter.select("Video editing kaise karu?", agents).id)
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

    @Test fun meetingOnlyInvitesSpecialistsRelevantToTheObjective() {
        assertEquals(
            listOf("editor"),
            JarvisMeetingWorkflow.stages("Create a reel about video editing", agents).map { it.id }
        )
    }

    @Test fun broadMessageGetsHelpfulResearchFallbackInsteadOfRolePickerQuestion() {
        assertEquals("research", JarvisMeetingAgentRouter.select("Can you help me?", agents).id)
        assertEquals(listOf("research"), JarvisMeetingWorkflow.stages("Can you help me?", agents).map { it.id })
    }

    @Test fun normalMessageStillSelectsOnlyOneSpecialist() {
        assertEquals("editor", JarvisMeetingAgentRouter.select("Please edit my video", agents).id)
    }

    @Test fun seoRequestRoutesToSeoSpecialist() {
        assertEquals("seo", JarvisMeetingAgentRouter.select("SEO keywords and hashtags for my reel", agents).id)
    }

    @Test fun postingTimeRequestRoutesToPostingStrategist() {
        assertEquals("posting_time", JarvisMeetingAgentRouter.select("Best time to post this reel", agents).id)
    }

    @Test fun publishingRequestRoutesToPublishingManager() {
        assertEquals("publishing", JarvisMeetingAgentRouter.select("Prepare the publishing checklist", agents).id)
    }

    @Test fun rosterQuestionInEnglishRoutesToManager() {
        assertEquals(true, JarvisMeetingAgentRouter.isManagerRequest("How many team members are there and who does what?"))
    }

    @Test fun rosterQuestionInHindiRomanRoutesToManager() {
        assertEquals(true, JarvisMeetingAgentRouter.isManagerRequest("Team mein kitne members hain aur kon kya kaam karta hai?"))
    }

    @Test fun singleSpeakerChoosesStrongestIntentInsteadOfFirstRoleInRoster() {
        assertEquals("editor", JarvisMeetingAgentRouter.select("Research the best video editing workflow and explain how to cut clips", agents).id)
    }

    @Test fun directSpecialistAddressStillOverridesTopicScoring() {
        assertEquals("seo", JarvisMeetingAgentRouter.select("SEO, research karke is reel ke hashtags do", agents).id)
    }
}
