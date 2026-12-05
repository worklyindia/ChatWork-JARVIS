package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisSpecialistProfilesTest {
    @Test
    fun mobileUiRequestSelectsVisionAppKnowledgeAndSafetyRoles() {
        val selected = JarvisSpecialistProfiles.forGoal("WhatsApp permission screenshot screen par open karo")
            .map { it.id }
        assertTrue("screen_vision" in selected)
        assertTrue("app_knowledge" in selected)
        assertTrue("safety_verifier" in selected)
    }

    @Test
    fun voiceAndTypingLanguageRequestSelectsVoiceLanguageRole() {
        val selected = JarvisSpecialistProfiles.forGoal("Hindi voice aur Gujarati typing language set karo")
            .map { it.id }
        assertTrue("voice_language" in selected)
        assertTrue("safety_verifier" in selected)
    }

    @Test
    fun ordinaryRequestGetsPlannerAndSafetyWithoutUnrelatedRoles() {
        val selected = JarvisSpecialistProfiles.forGoal("Explain how rainbows form")
            .map { it.id }
        assertEquals(listOf("task_planner", "safety_verifier"), selected)
    }

    @Test
    fun specialistSelectionIsBoundedAndAlwaysIncludesSafetyReviewer() {
        val selected = JarvisSpecialistProfiles.forGoal(
            "Fix app screenshot voice memory research code WhatsApp YouTube video script settings"
        )
        assertTrue(selected.size <= 5)
        assertTrue(selected.any { it.id == "safety_verifier" })
    }
}
