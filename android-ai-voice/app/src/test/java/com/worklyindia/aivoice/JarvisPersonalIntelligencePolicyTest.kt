package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisPersonalIntelligencePolicyTest {
    @Test fun capturesClearPersonalProfileAndImportantDateStatements() {
        assertEquals("profile", JarvisPersonalIntelligence.categoryOf("My name is Vishal."))
        assertEquals("important_date", JarvisPersonalIntelligence.categoryOf("My birthday is 12 May."))
        assertEquals("important_date", JarvisPersonalIntelligence.categoryOf("My anniversary is 10 December."))
    }

    @Test fun capturesPreferencesGoalsAndLifeEvents() {
        assertEquals("preference", JarvisPersonalIntelligence.categoryOf("I prefer Gujarati replies."))
        assertEquals("preference", JarvisPersonalIntelligence.categoryOf("I like travelling."))
        assertEquals("goal_or_project", JarvisPersonalIntelligence.categoryOf("My Workly project is important to me."))
        assertEquals("life_event", JarvisPersonalIntelligence.categoryOf("Today I went to Ahmedabad."))
    }

    @Test fun capturesSupportedHindiAndGujaratiPersonalStatements() {
        assertEquals("profile", JarvisPersonalIntelligence.categoryOf("મારું નામ વિશાલ છે"))
        assertEquals("important_date", JarvisPersonalIntelligence.categoryOf("મારો જન્મદિવસ 12 મે છે"))
        assertEquals("preference", JarvisPersonalIntelligence.categoryOf("मुझे गुजराती पसंद है"))
    }

    @Test fun questionsAndAmbiguousStatementsAreNotPromotedToLongTermMemory() {
        assertNull(JarvisPersonalIntelligence.categoryOf("What is my birthday?"))
        assertNull(JarvisPersonalIntelligence.categoryOf("Ahmedabad is a city."))
        assertNull(JarvisPersonalIntelligence.categoryOf("Tell me a joke."))
        assertNull(JarvisPersonalIntelligence.categoryOf("Hello"))
    }
}
