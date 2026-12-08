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

    @Test fun videoEditingQuestionSelectsOnlyEditor() {
        assertEquals("editor", JarvisMeetingAgentRouter.select("Video editing kaise karu?", agents).id)
    }

    @Test fun asksWhoEditsVideoRoutesToEditor() {
        assertEquals("editor", JarvisMeetingAgentRouter.select("Video edit kon karta hai?", agents).id)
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

    @Test fun managerRosterAnswerUsesDirectManagerIntroductionAndCountsNineTeamMembers() {
        val reply = JarvisMeetingAgentRouter.rosterReply("Manager, team members kitne hain aur kaun kya kaam karta hai?")
        org.junit.Assert.assertNotNull(reply)
        val answer = reply.orEmpty()
        assertEquals(true, answer.contains("9 Team Members"))
        assertEquals(true, answer.contains("Main aapka Manager hoon"))
        assertEquals(true, answer.contains("Aap meeting ke Host hain"))
        assertEquals(false, answer.contains("ChatWork JARVIS"))
        assertEquals(false, answer.contains("total 11 participants"))
        listOf("Research", "Script", "Voice", "Visual", "Editor", "SEO", "Posting Time", "Publishing", "DM & Growth")
            .forEach { role -> assertEquals("Missing role: $role", true, answer.contains(role)) }
    }

    @Test fun explicitSpecialistAddressKeepsEveryOtherMemberSilent() {
        assertEquals("research", JarvisMeetingAgentRouter.explicitlyAddressedRole("Research, aaj ka trend batao"))
        assertEquals("research", JarvisMeetingAgentRouter.explicitlyAddressedRole("Boss, Research ko bolo aaj ka trend batao"))
        assertEquals("research", JarvisMeetingAgentRouter.explicitlyAddressedRole("Mujhe Research se batao"))
        assertEquals("seo", JarvisMeetingAgentRouter.explicitlyAddressedRole("Please SEO, keyword plan batao"))
        assertEquals(listOf("research"), JarvisMeetingWorkflow.stages("Research, aaj ka trend batao", agents).map { it.id })
    }
    @Test fun explicitlyNamedSpecialistOverridesOtherTopicMatches() {
        assertEquals(
            listOf("seo"),
            JarvisMeetingWorkflow.stages("SEO, script aur editor ke liye keywords batao", agents).map { it.id }
        )
        assertEquals(
            listOf("visual"),
            JarvisMeetingWorkflow.stages("Boss, Visual ko bolo storyboard banao, SEO ka kaam baad mein", agents).map { it.id }
        )
    }

    @Test fun managerIsRecognizedAsCoordinatorNotResearchFallback() {
        assertEquals("manager", JarvisMeetingAgentRouter.explicitlyAddressedRole("Manager, team members kitne hain?"))
    }
    @Test fun savedMeetingHistoryRetrievesOlderHostQuestionsByTopic() {
        val history = (1..12).joinToString("\n") { "You: unrelated planning note $it" } +
            "\nYou: Workly India job board traffic plan and SEO decisions" +
            "\nResearch: We agreed to verify India traffic sources before changing SEO." +
            (13..22).joinToString("\n") { "You: unrelated meeting note $it" } +
            "\nYou: today's unrelated cricket question"
        val context = JarvisMeetingHistoryContext.relevant("Workly India job board SEO", history)
        assertEquals(true, context.contains("Workly India job board traffic plan"))
        assertEquals(true, context.contains("today's unrelated cricket question"))
    }
}
