package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisCreatorProductionPipelineTest {
    @Test fun allSixSpecialistsAreRegisteredAndRunInOrder() {
        val pipeline = JarvisCreatorProductionPipeline()
        assertEquals(JarvisCreatorStage.entries.toSet(), pipeline.registeredStages())
        val result = pipeline.runMeeting(
            JarvisCreatorMeetingInput(
                topic = "Android productivity",
                goal = "Explain three practical tips",
                sourceNotes = "User-provided notes: use focus mode and notification controls.",
                profile = JarvisCreatorProfile(language = "Hindi", tone = "Friendly", niche = "Technology")
            )
        )
        assertTrue(result.report, result.completed)
        assertNull(result.failedStage)
        assertEquals(JarvisCreatorStage.entries, result.outputs.map { it.stage })
        assertTrue(result.output(JarvisCreatorStage.SCRIPT).orEmpty().contains("Hindi"))
        assertTrue(result.output(JarvisCreatorStage.VOICE).orEmpty().contains("VOICEOVER"))
        assertTrue(result.output(JarvisCreatorStage.VISUAL).orEmpty().contains("STORYBOARD"))
        assertTrue(result.output(JarvisCreatorStage.EDITOR).orEmpty().contains("EDL"))
        assertTrue(result.output(JarvisCreatorStage.DM).orEmpty().contains("draft only"))
    }

    @Test fun creatorRouteIdsMatchTheActuallyRegisteredStageHandlers() {
        val pipeline = JarvisCreatorProductionPipeline()
        val route = JarvisSpecialistSkillHandoff.forSpecialists(setOf("content_voice_visual")).single()
        assertEquals(route.skillIds, pipeline.registeredSkillIds())
    }

    @Test fun failedStagePreservesEarlierOutputsAndStopsLaterHandoffs() {
        val handlers = JarvisCreatorStage.entries.associateWith { stage ->
            JarvisCreatorProductionPipeline.StageHandler { _, previous ->
                if (stage == JarvisCreatorStage.VOICE) error("voice runtime unavailable")
                "${stage.name}:$previous"
            }
        }
        val result = JarvisCreatorProductionPipeline(handlers).runMeeting(
            JarvisCreatorMeetingInput(topic = "Test topic", goal = "Test goal")
        )
        assertFalse(result.completed)
        assertEquals(JarvisCreatorStage.VOICE, result.failedStage)
        assertEquals(listOf(JarvisCreatorStage.RESEARCH, JarvisCreatorStage.SCRIPT), result.outputs.map { it.stage })
        assertTrue(result.report.contains("Earlier verified stage outputs were preserved"))
    }

    @Test fun missingResearchNotesAreExplicitlyMarkedUnverified() {
        val result = JarvisCreatorProductionPipeline().runMeeting(
            JarvisCreatorMeetingInput(topic = "AI news", goal = "Summarize recent changes")
        )
        assertTrue(result.completed)
        assertTrue(result.output(JarvisCreatorStage.RESEARCH).orEmpty().contains("unverified"))
    }

    @Test fun invalidMeetingStopsBeforeAnySpecialistRuns() {
        val result = JarvisCreatorProductionPipeline().runMeeting(
            JarvisCreatorMeetingInput(topic = "", goal = "Make a short video")
        )
        assertFalse(result.completed)
        assertNull(result.failedStage)
        assertTrue(result.outputs.isEmpty())
    }

    @Test fun publishingAndDmRemainDraftOnly() {
        val result = JarvisCreatorProductionPipeline().runMeeting(
            JarvisCreatorMeetingInput(topic = "Useful tips", goal = "Share two tips")
        )
        assertTrue(result.completed)
        val dm = result.output(JarvisCreatorStage.DM).orEmpty()
        assertTrue(dm.contains("no post or DM was sent"))
        assertTrue(result.report.contains("were not performed"))
    }
}
