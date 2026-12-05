package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisSpecialistSkillHandoffTest {
    @Test fun screenAndAppSpecialistsRouteToNativeAndroidHandlers() {
        val routes = JarvisSpecialistSkillHandoff.forSpecialists(setOf("screen_vision", "app_knowledge"))
        assertEquals(setOf("screen_vision", "app_knowledge"), routes.map { it.specialistId }.toSet())
        assertTrue(routes.flatMap { it.skillIds }.contains("android.tap_text"))
        assertTrue(routes.first { it.specialistId == "screen_vision" }.evidenceRequired.contains("Fresh"))
    }
    @Test fun voiceAndMultiAppHandoffsRequireExactTextAndPerStepVerification() {
        val routes = JarvisSpecialistSkillHandoff.forSpecialists(setOf("voice_language", "multi_app_execution"))
        assertTrue(routes.first { it.specialistId == "voice_language" }.evidenceRequired.contains("preserve dictated message text exactly"))
        assertTrue(routes.first { it.specialistId == "multi_app_execution" }.stopCondition.contains("never replay"))
    }
    @Test fun actionTypeMapsOnlyToValidatedAndroidSkillIds() {
        assertEquals("android.tap_text", JarvisSpecialistSkillHandoff.androidSkillId("tap_text"))
        assertNull(JarvisSpecialistSkillHandoff.androidSkillId("../send"))
        assertNull(JarvisSpecialistSkillHandoff.androidSkillId(""))
    }
}