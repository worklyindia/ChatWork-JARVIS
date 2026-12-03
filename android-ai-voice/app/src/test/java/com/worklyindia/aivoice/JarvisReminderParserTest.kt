package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class JarvisReminderParserTest {
    private fun localTime(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance().apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test fun parsesHindiHinglishTomorrowMorningReminder() {
        val now = localTime(2026, 12, 1, 18)
        val result = JarvisReminderParser.parse("Jarvis, kal subah 9 baje yaad dila dena", now)
        assertTrue(result is JarvisReminderParser.Result.Ready)
        val reminder = (result as JarvisReminderParser.Result.Ready).reminder
        val actual = Calendar.getInstance().apply { timeInMillis = reminder.triggerAtMillis }
        assertEquals(2, actual.get(Calendar.DAY_OF_MONTH))
        assertEquals(9, actual.get(Calendar.HOUR_OF_DAY))
        assertEquals("Reminder", reminder.title)
    }

    @Test fun extractsTheReminderSubjectInsteadOfSavingTheWholeCommand() {
        val now = localTime(2026, 12, 1, 8)
        val result = JarvisReminderParser.parse("kal subah 9 baje doctor appointment yaad dila dena", now)
        assertTrue(result is JarvisReminderParser.Result.Ready)
        assertEquals("doctor appointment", (result as JarvisReminderParser.Result.Ready).reminder.title)
    }

    @Test fun parsesHindiReminderAndCleansDateWordsFromTitle() {
        val now = localTime(2026, 12, 1, 8)
        val result = JarvisReminderParser.parse("कल सुबह 9 बजे दवाई लेने की याद दिला देना", now)
        assertTrue(result is JarvisReminderParser.Result.Ready)
        val reminder = (result as JarvisReminderParser.Result.Ready).reminder
        assertEquals("दवाई लेने की", reminder.title)
    }

    @Test fun asksAmPmWhenTimeIsAmbiguous() {
        val now = localTime(2026, 12, 1, 8)
        val result = JarvisReminderParser.parse("kal 9 baje yaad dila dena", now)
        assertTrue(result is JarvisReminderParser.Result.NeedsClarification)
    }

    @Test fun parsesRelativeMinutes() {
        val now = localTime(2026, 12, 1, 8)
        val result = JarvisReminderParser.parse("remind me in 10 minutes", now)
        assertTrue(result is JarvisReminderParser.Result.Ready)
        assertEquals(now + 10 * 60_000L, (result as JarvisReminderParser.Result.Ready).reminder.triggerAtMillis)
    }

    @Test fun parsesHindiRelativeMinutes() {
        val now = localTime(2026, 12, 1, 8)
        val result = JarvisReminderParser.parse("10 मिनट बाद दवाई याद दिला देना", now)
        assertTrue(result is JarvisReminderParser.Result.Ready)
        val reminder = (result as JarvisReminderParser.Result.Ready).reminder
        assertEquals(now + 10 * 60_000L, reminder.triggerAtMillis)
        assertEquals("दवाई", reminder.title)
    }

    @Test fun asksForTimeWhenOnlyReminderIntentWasGiven() {
        assertTrue(JarvisReminderParser.parse("mujhe kal yaad dila dena").let {
            it is JarvisReminderParser.Result.NeedsClarification
        })
    }

    @Test fun ignoresNonReminderRequests() {
        assertSame(JarvisReminderParser.Result.NotReminder, JarvisReminderParser.parse("kal subah 9 baje weather batao"))
    }
}
