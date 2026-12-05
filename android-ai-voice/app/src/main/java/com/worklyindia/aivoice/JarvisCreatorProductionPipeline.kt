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
    RESEARCH, SCRIPT, VOICE, VISUAL, EDITOR, DM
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
 * Six explicitly registered native stage handlers. Each stage consumes the prior
 * stage output, returns a bounded artifact, and stops the meeting on failure.
 */
class JarvisCreatorProductionPipeline(
    private val handlers: Map<JarvisCreatorStage, StageHandler> = defaultHandlers()
) {
    fun interface StageHandler {
        fun execute(input: JarvisCreatorMeetingInput, previous: String): String
    }

    init {
        require(handlers.keys == JarvisCreatorStage.entries.toSet()) {
            "Every creator specialist must have exactly one registered native handler."
        }
    }

    fun registeredStages(): Set<JarvisCreatorStage> = handlers.keys.toSet()

    fun registeredSkillIds(): Set<String> =
        handlers.keys.map { "creator.${it.name.lowercase()}" }.toSet()

    companion object {
        private fun defaultHandlers(): Map<JarvisCreatorStage, StageHandler> = mapOf(
            JarvisCreatorStage.RESEARCH to StageHandler { input, _ ->
                val notes = input.sourceNotes.trim()
                if (notes.isBlank()) {
                    "Research brief for: ${input.topic}\\nNo external research source was supplied. Treat factual claims, statistics and dates as unverified; add sourced findings before publishing."
                } else {
                    "Research brief for: ${input.topic}\\nSource notes supplied by user:\\n${notes}\\nVerify source quality and dates before publishing."
                }
            },
            JarvisCreatorStage.SCRIPT to StageHandler { input, research ->
                val p = input.profile.normalized()
                "SCRIPT | ${input.durationSeconds}s | ${p.language} | ${p.tone}\\nHook: ${input.topic} — here's what you need to know.\\n\\nCore: ${input.goal}\\n\\nEvidence guard: ${research.lineSequence().firstOrNull().orEmpty()}\\n\\nClose: ${p.callToAction}"
            },
            JarvisCreatorStage.VOICE to StageHandler { input, script ->
                "VOICEOVER DIRECTION | ${input.profile.normalized().language} | ${input.profile.normalized().tone}\\nRead the following script naturally, with a clear opening, measured pacing and a short pause before the call to action.\\n\\n$script\\n\\nAudio rendering is not performed by this text pipeline."
            },
            JarvisCreatorStage.VISUAL to StageHandler { input, script ->
                "VISUAL STORYBOARD | ${input.durationSeconds}s\\n0–3s: Strong title card for “${input.topic}”.\\n3–${(input.durationSeconds * 0.65).toInt()}s: Demonstrate the main idea with readable on-screen keywords.\\nFinal section: Show the key takeaway and CTA.\\n\\nMatch visuals to this voice track:\\n${script.take(2200)}\\n\\nImage/video assets are not rendered by this text pipeline."
            },
            JarvisCreatorStage.EDITOR to StageHandler { input, visual ->
                "EDITOR EDL | Platform: ${input.profile.normalized().platforms}\\n1. Keep the opening hook in the first 3 seconds.\\n2. Cut pauses and repeated phrases; retain the full factual caveats.\\n3. Add captions in ${input.profile.normalized().language}; maintain safe margins.\\n4. Use the storyboard below as the shot order:\\n${visual.take(2400)}\\n\\nNo media file has been edited or exported."
            },
            JarvisCreatorStage.DM to StageHandler { input, editor ->
                val p = input.profile.normalized()
                "PUBLISHING COPY DRAFT | ${p.platforms}\\nCaption: ${input.topic}\\n\\n${input.goal}\\n\\n${p.callToAction}\\n\\nHashtags: #${p.niche.replace(Regex("[^A-Za-z0-9]"), "")} #ShortVideo #Creator\\n\\nDM follow-up draft: Thanks for your interest! Here's the key takeaway: ${input.goal}\\n\\nThis is a draft only; no post or DM was sent.\\n\\nEditor handoff received: ${editor.isNotBlank()}"
            }
        )
    }

    fun runMeeting(input: JarvisCreatorMeetingInput): JarvisCreatorMeetingResult {
        val invalid = input.validate()
        if (invalid != null) return JarvisCreatorMeetingResult(false, null, emptyList(), invalid)
        val outputs = mutableListOf<JarvisCreatorStageOutput>()
        var previous = ""
        for (stage in JarvisCreatorStage.entries) {
            val handler = handlers[stage]
                ?: return JarvisCreatorMeetingResult(false, stage, outputs.toList(), "No native handler registered for $stage.")
            val result = runCatching { handler.execute(input, previous).trim() }
                .getOrElse { error ->
                    return JarvisCreatorMeetingResult(
                        completed = false,
                        failedStage = stage,
                        outputs = outputs.toList(),
                        report = "$stage failed: ${error.message ?: error.javaClass.simpleName}. Earlier verified stage outputs were preserved; later stages were not run."
                    )
                }
            if (result.isBlank() || result.length > 12000) {
                return JarvisCreatorMeetingResult(
                    completed = false,
                    failedStage = stage,
                    outputs = outputs.toList(),
                    report = "$stage returned an empty or oversized result. Earlier stage outputs were preserved; later stages were not run."
                )
            }
            outputs += JarvisCreatorStageOutput(stage, result)
            previous = result
        }
        return JarvisCreatorMeetingResult(
            completed = true,
            failedStage = null,
            outputs = outputs.toList(),
            report = "Creator meeting complete: Research → Script → Voice → Visual → Editor → DM. Six native text handlers ran in order. Research sources must be checked; audio/video rendering, publishing and DM sending were not performed."
        )
    }
}
