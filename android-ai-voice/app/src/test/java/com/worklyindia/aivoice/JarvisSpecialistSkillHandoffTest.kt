package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisSpecialistSkillHandoffTest {
    @Test fun screenAndAppSpecialistsRouteOnlyToRealAndroidActions() {
        val routes = JarvisSpecialistSkillHandoff.forSpecialists(setOf("screen_vision", "app_knowledge"))
        assertEquals(setOf("screen_vision", "app_knowledge"), routes.map { it.specialistId }.toSet())
        assertTrue(routes.flatMap { it.skillIds }.contains("android.tap_text"))
        assertTrue(routes.flatMap { it.skillIds }.contains("android.open_app"))
        assertTrue(routes.flatMap { it.skillIds }.none { it in setOf("android.screen_inspect", "android.screenshot_ocr") })
    }

    @Test fun voiceAndMultiAppHandoffsRequireExactTextAndPerStepVerification() {
        val routes = JarvisSpecialistSkillHandoff.forSpecialists(setOf("voice_language", "multi_app_execution"))
        assertTrue(routes.first { it.specialistId == "voice_language" }.evidenceRequired.contains("preserve dictated message text exactly"))
        assertTrue(routes.first { it.specialistId == "multi_app_execution" }.stopCondition.contains("never replay"))
    }

    @Test fun creatorRolesMapToNineRegisteredNativePipelineStages() {
        val route = JarvisSpecialistSkillHandoff.forSpecialists(setOf("content_voice_visual")).single()
        assertEquals(
            setOf("creator.research", "creator.script", "creator.voice", "creator.visual", "creator.editor", "creator.seo", "creator.posting_time", "creator.publishing", "creator.dm"),
            route.skillIds
        )
    }

    @Test fun reviewOnlyRolesDoNotAdvertiseFakeExecutableSkills() {
        val routes = JarvisSpecialistSkillHandoff.forSpecialists(setOf("memory_curator", "research", "developer_qa", "safety_verifier"))
        assertEquals(4, routes.size)
        assertTrue(routes.all { it.skillIds.isEmpty() })
        assertTrue(JarvisSpecialistSkillHandoff.promptContext(setOf("research")).contains("review-only"))
    }

    @Test fun actionTypeMapsOnlyToValidatedAndroidSkillIds() {
        assertEquals("android.tap_text", JarvisSpecialistSkillHandoff.androidSkillId("tap_text"))
        assertNull(JarvisSpecialistSkillHandoff.androidSkillId("../send"))
        assertNull(JarvisSpecialistSkillHandoff.androidSkillId(""))
    }
}
