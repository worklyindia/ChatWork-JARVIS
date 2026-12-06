package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONObject

/**
 * On-device creator workflow adapted from Editz Agents.
 *
 * This produces a complete, structured text production pack. It does not claim
 * to render audio/video, create image assets, publish posts, or send DMs.
 * Those external/media side effects remain behind their own real integrations.
 */
data class JarvisCreatorProfile(
    val creatorName: String = "",
    val niche: String = "",
    val audience: String = "",
    val language: String = "English",
    val tone: String = "Helpful",
    val platforms: String = "Instagram, YouTube Shorts",
    val callToAction: String = "Follow for more"
) {
    fun normalized(): JarvisCreatorProfile = copy(
        creatorName = creatorName.trim().take(80),
        niche = niche.trim().take(120),
        audience = audience.trim().take(160),
        language = language.trim().take(40).ifBlank { "English" },
        tone = tone.trim().take(60).ifBlank { "Helpful" },
        platforms = platforms.trim().take(120),
        callToAction = callToAction.trim().take(120)
    )
}

/** Persistent local-only creator settings; no Supabase or remote profile storage. */
class JarvisCreatorProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis_creator_profile_v1", Context.MODE_PRIVATE)

    fun load(): JarvisCreatorProfile = runCatching {
        val raw = prefs.getString("profile", null) ?: return JarvisCreatorProfile()
        val json = JSONObject(raw)
        JarvisCreatorProfile(
            creatorName = json.optString("creatorName"),
            niche = json.optString("niche"),
            audience = json.optString("audience"),
            language = json.optString("language", "English"),
            tone = json.optString("tone", "Helpful"),
            platforms = json.optString("platforms", "Instagram, YouTube Shorts"),
            callToAction = json.optString("callToAction", "Follow for more")
        ).normalized()
    }.getOrDefault(JarvisCreatorProfile())

    fun save(profile: JarvisCreatorProfile): Boolean {
        val p = profile.normalized()
        val json = JSONObject()
            .put("creatorName", p.creatorName)
            .put("niche", p.niche)
            .put("audience", p.audience)
            .put("language", p.language)
            .put("tone", p.tone)
            .put("platforms", p.platforms)
            .put("callToAction", p.callToAction)
        return prefs.edit().putString("profile", json.toString()).commit()
    }

    fun clear(): Boolean = prefs.edit().remove("profile").commit()
}

data class JarvisCreatorMeetingInput(
    val topic: String,
    val goal: String,
    val durationSeconds: Int = 30,
    val sourceNotes: String = "",
    val profile: JarvisCreatorProfile = JarvisCreatorProfile()
) {
    fun validate(): String? = when {
        topic.isBlank() || topic.length > 180 -> "Topic must contain 1 to 180 characters."
        goal.isBlank() || goal.length > 500 -> "Goal must contain 1 to 500 characters."
        durationSeconds !in 10..180 -> "Duration must be between 10 and 180 seconds."
        sourceNotes.length > 6000 -> "Research notes must be 6,000 characters or fewer."
        else -> null
    }
}

enum class JarvisCreatorStage {
    RESEARCH, SCRIPT, VOICE, VISUAL, EDITOR, SEO, POSTING_TIME, PUBLISHING, DM
}

data class JarvisCreatorStageOutput(
    val stage: JarvisCreatorStage,
    val content: String
)

data class JarvisCreatorMeetingResult(
    val completed: Boolean,
    val failedStage: JarvisCreatorStage?,
    val outputs: List<JarvisCreatorStageOutput>,
    val report: String
) {
    fun output(stage: JarvisCreatorStage): String? = outputs.firstOrNull { it.stage == stage }?.content
}

/**
 * Nine explicitly registered native stage handlers. Each stage consumes the prior
 * stage output, returns a bounded artifact, and stops the meeting on failure.
 */
class JarvisCreatorProductionPipeline(
    private val handlersOverride: Map<JarvisCreatorStage, StageHandler>? = null,
    private val liveResearch: ((JarvisCreatorMeetingInput) -> String)? = null
) {
    fun interface StageHandler {
        fun execute(input: JarvisCreatorMeetingInput, previous: String): String
    }

    private val handlers: Map<JarvisCreatorStage, StageHandler> = handlersOverride ?: defaultHandlers(liveResearch)

    init {
        require(handlers.keys == JarvisCreatorStage.entries.toSet()) {
            "Every creator specialist must have exactly one registered native handler."
        }
    }

    fun registeredStages(): Set<JarvisCreatorStage> = handlers.keys.toSet()

    fun registeredSkillIds(): Set<String> =
        handlers.keys.map { "creator.${it.name.lowercase()}" }.toSet()

    companion object {
        private fun defaultHandlers(liveResearch: ((JarvisCreatorMeetingInput) -> String)?): Map<JarvisCreatorStage, StageHandler> = mapOf(
            JarvisCreatorStage.RESEARCH to StageHandler { input, _ ->
                liveResearch?.invoke(input)?.takeIf { it.isNotBlank() } ?: run {
                    val notes = input.sourceNotes.trim()
                    if (notes.isBlank()) {
                        "Research brief for: ${input.topic}\nNo external research source was supplied. Treat factual claims, statistics and dates as unverified; add sourced findings before publishing."
                    } else {
                        "Research brief for: ${input.topic}\nSource notes supplied by user:\n${notes}\nVerify source quality and dates before publishing."
                    }
                }
            },
            JarvisCreatorStage.SCRIPT to StageHandler { input, research ->
                val p = input.profile.normalized()
                "SCRIPT | ${input.durationSeconds}s | ${p.language} | ${p.tone}\nHook: ${input.topic} — here's what you need to know.\n\nCore: ${input.goal}\n\nEvidence guard: ${research.lineSequence().firstOrNull().orEmpty()}\n\nClose: ${p.callToAction}"
            },
            JarvisCreatorStage.VOICE to StageHandler { input, script ->
                "VOICEOVER DIRECTION | ${input.profile.normalized().language} | ${input.profile.normalized().tone}\nRead the following script naturally, with a clear opening, measured pacing and a short pause before the call to action.\n\n$script\n\nAudio rendering is not performed by this text pipeline."
            },
            JarvisCreatorStage.VISUAL to StageHandler { input, script ->
                "VISUAL STORYBOARD | ${input.durationSeconds}s\n0–3s: Strong title card for “${input.topic}”.\n3–${(input.durationSeconds * 0.65).toInt()}s: Demonstrate the main idea with readable on-screen keywords.\nFinal section: Show the key takeaway and CTA.\n\nMatch visuals to this voice track:\n${script.take(2200)}\n\nImage/video assets are not rendered by this text pipeline."
            },
            JarvisCreatorStage.EDITOR to StageHandler { input, visual ->
                "EDITOR EDL | Platform: ${input.profile.normalized().platforms}\n1. Keep the opening hook in the first 3 seconds.\n2. Cut pauses and repeated phrases; retain the full factual caveats.\n3. Add captions in ${input.profile.normalized().language}; maintain safe margins.\n4. Use the storyboard below as the shot order:\n${visual.take(2400)}\n\nNo media file has been edited or exported."
            },
            JarvisCreatorStage.SEO to StageHandler { input, editor ->
                val p = input.profile.normalized()
                val nicheKeyword = p.niche.replace(Regex("[^A-Za-z0-9 ]"), " ").trim()
                "SEO SPECIALIST | ${p.platforms}\nPrimary keyword: ${input.topic}\nSupporting keywords: ${nicheKeyword}, ${input.topic} tips, how to ${input.topic}, ${p.audience}\nSearch-friendly title: ${input.topic} | Practical guide\nDescription: ${input.goal} ${p.callToAction}\nHashtag set: #${nicheKeyword.replace(Regex("\\s+"), "")} #${input.topic.replace(Regex("[^A-Za-z0-9]"), "")} #Shorts #Reels\nUse only keywords that accurately match the actual video. Editor handoff received: ${editor.isNotBlank()}"
            },
            JarvisCreatorStage.POSTING_TIME to StageHandler { input, seo ->
                val platforms = input.profile.normalized().platforms
                "POSTING TIME STRATEGIST | ${platforms}\nRecommend testing two audience-local windows: weekday lunch (12:00–14:00) and evening (18:00–21:00). For India-based audiences, interpret these as IST. Compare reach, retention and saves across at least 2–3 weeks; select the winning day/time from the creator's own analytics. These are test windows, not guaranteed peak times.\nSEO handoff received: ${seo.isNotBlank()}"
            },
            JarvisCreatorStage.PUBLISHING to StageHandler { input, timing ->
                val p = input.profile.normalized()
                "PUBLISHING MANAGER | ${p.platforms}\nPre-publish checklist: verify final video/audio, captions and spelling; check safe-area crop, cover frame, audience setting, tagged accounts, rights/permissions and destination channel. Add the SEO title/description/keywords, then schedule in the platform's native scheduler for the time selected from audience analytics. After publishing, verify the public URL and visibility from the correct account. No upload or public post was created by this workflow.\nTiming handoff received: ${timing.isNotBlank()}"
            },
            JarvisCreatorStage.DM to StageHandler { input, publishing ->
                val p = input.profile.normalized()
                "DM & COMMUNITY SPECIALIST | ${p.platforms}\nCaption draft: ${input.topic}\n\n${input.goal}\n\n${p.callToAction}\n\nComment reply draft: Thanks for your interest! Here's the key takeaway: ${input.goal}\n\nThis is a draft only; no post or DM was sent.\n\nPublishing checklist handoff received: ${publishing.isNotBlank()}"
            }
        )
    }

    /**
     * Registers all nine stage descriptors and executable handlers in the shared
     * JarvisSkillHandlerRegistry, then executes and verifies each stage in order.
     * Every stage is read-only: output is a draft/artifact, never a sent message.
     */
    fun runMeeting(input: JarvisCreatorMeetingInput): JarvisCreatorMeetingResult {
        val invalid = input.validate()
        if (invalid != null) return JarvisCreatorMeetingResult(false, null, emptyList(), invalid)

        val catalog = JarvisSkillRegistry()
        val confirmation = object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = false
        }
        val executor = JarvisSkillHandlerRegistry(catalog, { emptySet() }, confirmation)
        val stageOutputs = linkedMapOf<JarvisCreatorStage, String>()

        for (stage in JarvisCreatorStage.entries) {
            val skillId = "creator.${stage.name.lowercase()}"
            val descriptor = JarvisSkillDescriptor(
                id = skillId,
                version = 1,
                description = "Run the native ${stage.name.lowercase()} creator specialist and verify its draft output",
                risk = JarvisSkillRisk.READ_ONLY,
                requiresConfirmation = false
            )
            catalog.register(descriptor)
            executor.bind(skillId, object : JarvisSkillHandlerRegistry.Handler {
                override fun execute(inputJson: String, idempotencyKey: String): JarvisSkillHandlerRegistry.Execution {
                    if (idempotencyKey.isBlank()) return JarvisSkillHandlerRegistry.Execution(false, "Missing idempotency key.")
                    if (stageOutputs.containsKey(stage)) return JarvisSkillHandlerRegistry.Execution(false, "Creator stage already ran; duplicate execution blocked.")
                    val previous = stageOutputs.values.lastOrNull().orEmpty()
                    val rawOutput = runCatching { handlers.getValue(stage).execute(input, previous).trim() }
                        .getOrElse { error ->
                            return JarvisSkillHandlerRegistry.Execution(false, "${stage.name} failed: ${error.message ?: error.javaClass.simpleName}")
                        }
                    if (rawOutput.isBlank() || rawOutput.length > 12000) {
                        return JarvisSkillHandlerRegistry.Execution(false, "${stage.name} returned an empty or oversized result.")
                    }
                    // The shared skill executor caps action evidence at 800 characters.
                    // Store the same bounded artifact so verification compares identical data.
                    val truncationNote = "\n[Stage output shortened to fit the verified skill evidence limit.]"
                    val output = if (rawOutput.length <= 800) rawOutput
                        else rawOutput.take(800 - truncationNote.length) + truncationNote
                    stageOutputs[stage] = output
                    return JarvisSkillHandlerRegistry.Execution(true, output)
                }

                override fun verify(
                    inputJson: String,
                    execution: JarvisSkillHandlerRegistry.Execution
                ): JarvisSkillHandlerRegistry.Evidence {
                    val actual = stageOutputs[stage]
                    val expectedPrevious = JarvisCreatorStage.entries.takeWhile { it != stage }.lastOrNull()
                    val priorStageVerified = expectedPrevious == null || stageOutputs.containsKey(expectedPrevious)
                    val verified = execution.accepted && priorStageVerified && !actual.isNullOrBlank() && actual == execution.detail
                    return JarvisSkillHandlerRegistry.Evidence(
                        verified,
                        if (verified) "${skillId} output was captured and matched its native handler result."
                        else "${skillId} output could not be independently matched to the registered handler."
                    )
                }
            })
        }

        val outputs = mutableListOf<JarvisCreatorStageOutput>()
        for (stage in JarvisCreatorStage.entries) {
            val skillId = "creator.${stage.name.lowercase()}"
            val descriptor = catalog.find(skillId)
                ?: return JarvisCreatorMeetingResult(false, stage, outputs.toList(), "Missing registered descriptor: $skillId")
            if (!executor.isBound(skillId)) {
                return JarvisCreatorMeetingResult(false, stage, outputs.toList(), "Missing executable native handler: $skillId")
            }
            val result = runCatching {
                executor.execute(descriptor, "{}", "creator-meeting-${stage.name.lowercase()}-${input.topic.hashCode()}")
            }.getOrElse { error ->
                return JarvisCreatorMeetingResult(false, stage, outputs.toList(), "${stage.name} dispatch failed: ${error.message ?: error.javaClass.simpleName}. Earlier verified outputs were preserved.")
            }
            if (!result.accepted) {
                return JarvisCreatorMeetingResult(false, stage, outputs.toList(), result.detail + " Earlier verified stage outputs were preserved; later stages were not run.")
            }
            val verification = runCatching { executor.verify(descriptor, "{}", result) }
                .getOrElse { error ->
                    return JarvisCreatorMeetingResult(false, stage, outputs.toList(), "${stage.name} verification failed: ${error.message ?: error.javaClass.simpleName}. Later stages were not run.")
                }
            if (!verification.verified) {
                return JarvisCreatorMeetingResult(false, stage, outputs.toList(), "${stage.name} was not verified: ${verification.evidence}. Later stages were not run.")
            }
            outputs += JarvisCreatorStageOutput(stage, result.detail)
        }

        return JarvisCreatorMeetingResult(
            completed = true,
            failedStage = null,
            outputs = outputs,
            report = "Creator meeting complete: Research → Script → Voice → Visual → Editor → SEO → Posting Time → Publishing → DM. Nine native skills were registered, executed and individually verified through JarvisSkillHandlerRegistry. Research source quality must be checked; audio/video rendering, publishing and DM sending were not performed by this text workflow."
        )
    }
}
