package com.worklyindia.aivoice

import java.util.Locale

/**
 * Editz Agents-inspired specialist role catalogue adapted for mobile JARVIS.
 *
 * These are bounded reasoning lenses for the existing Operations Manager, not
 * independent background processes or extra model/API calls. Native Android
 * actions remain owned by the existing skill handlers and MobileActionEngine.
 */
internal object JarvisSpecialistProfiles {
    data class Profile(
        val id: String,
        val title: String,
        val mission: String,
        val triggers: List<String> = emptyList(),
        val alwaysInclude: Boolean = false
    )

    private val catalogue = listOf(
        Profile(
            id = "screen_vision",
            title = "Screen & Vision Specialist",
            mission = "Interpret current screenshots, visible UI, OCR and visual state. Separate observed facts from guesses; request a fresh screen observation when the current screen is unknown.",
            triggers = listOf("screen", "screenshot", "photo", "image", "vision", "ocr", "display", "video", "camera", "what is on", "dikh", "dikha", "स्क्रीन", "फोटो", "છબી")
        ),
        Profile(
            id = "app_knowledge",
            title = "App & UI Knowledge Specialist",
            mission = "Identify the correct installed app and its actual UI flow, permissions and settings destination. Prefer learned/observed app knowledge over guessed taps; ask only for essential missing information.",
            triggers = listOf("app", "application", "permission", "setting", "settings", "menu", "button", "tap", "open", "launch", "whatsapp", "youtube", "instagram", "फोन", "ऐप", "सेटिंग", "પરમિશન", "એપ")
        ),
        Profile(
            id = "multi_app_execution",
            title = "Multi-App Execution Specialist",
            mission = "Decompose cross-app requests into ordered native Android actions. Hand each action to the existing allow-listed MobileActionEngine skill handler, verify the foreground app and resulting state before continuing, and stop on uncertain side effects.",
            triggers = listOf("between apps", "multiple apps", "across apps", "multi app", "then open", "after that", "send from", "copy from", "paste into", "ek app se", "dusre app", "do app", "एक ऐप", "दूसरे ऐप", "બે એપ", "એક એપમાંથી")
        ),
        Profile(
            id = "voice_language",
            title = "Voice & Language Specialist",
            mission = "Respect the configured conversation language, typing language and script separately. Preserve names and message intent; distinguish speech recognition, translation and text-to-speech requirements.",
            triggers = listOf("voice", "speech", "speak", "audio", "wake word", "tts", "stt", "transcri", "hindi", "gujarati", "language", "typing", "बोल", "आवाज़", "भाषा", "ગુજરાતી", "હિન્દી")
        ),
        Profile(
            id = "memory_curator",
            title = "Memory Curator",
            mission = "Use only relevant, consent-permitted local memory. Save durable user preferences only through existing memory consent flows; respect forget/delete requests and avoid duplicating facts.",
            triggers = listOf("remember", "memory", "forget", "recall", "preference", "yaad rakh", "bhool", "याद रख", "भूल", "યાદ રાખ", "ભૂલી")
        ),
        Profile(
            id = "research",
            title = "Research Specialist",
            mission = "Use available live research tools when freshness or external facts matter. Prefer primary sources, preserve exact source links, and clearly label uncertainty; never fabricate citations.",
            triggers = listOf("research", "search", "latest", "current", "today", "compare", "find", "look up", "news", "price", "review", "research", "खोज", "ताज़ा", "आज", "શોધ", "તુલના")
        ),
        Profile(
            id = "content_voice_visual",
            title = "Content, Voice & Visual Production Specialist",
            mission = "For requested creative deliverables, coordinate research, script/copy, voice direction, visual concept and editing checklist as one coherent production brief. Do not claim media was rendered or published unless a real tool confirms it.",
            triggers = listOf("reel", "shorts", "video script", "caption", "thumbnail", "voiceover", "voice over", "edit video", "editing", "social post", "content", "thumbnail", "રીલ", "वीडियो", "कैप्शन")
        ),
        Profile(
            id = "seo",
            title = "SEO Specialist",
            mission = "Create platform-specific searchable titles, primary and secondary keywords, accurate descriptions, captions and hashtag sets. Match metadata to the actual content; never keyword-stuff or promise rankings.",
            triggers = listOf("seo", "keywords", "hashtag", "hashtags", "search title", "description", "rank", "discoverability", "खोज शब्द", "હેશટેગ")
        ),
        Profile(
            id = "posting_time",
            title = "Posting Time Strategist",
            mission = "Recommend audience-local posting test windows for each platform. Prefer the creator's own analytics and timezone; label generic windows as hypotheses, never guaranteed best times.",
            triggers = listOf("best time", "posting time", "upload time", "when to upload", "when to post", "schedule post", "kab upload", "kab post", "कब डाल", "ક્યારે અપલોડ")
        ),
        Profile(
            id = "publishing",
            title = "Publishing Manager",
            mission = "Prepare the platform-specific pre-publish checklist, scheduling steps, visibility/audience checks and post-publication URL verification. Draft only unless an authorized publishing integration confirms the post.",
            triggers = listOf("publish", "publishing", "public", "upload", "schedule upload", "post it", "go live", "public kar", "अपलोड", "प्रकाशित", "પબ્લિશ")
        ),
        Profile(
            id = "developer_qa",
            title = "Developer & QA Specialist",
            mission = "Inspect implementation and test evidence, isolate root causes, preserve existing behavior, add focused regression tests and report build/device verification separately.",
            triggers = listOf("code", "github", "build", "apk", "crash", "error", "debug", "bug", "fix", "test", "compile", "workflow", "कोड", "बिल्ड", "एरर", "સમસ્યા", "બગ")
        ),
        Profile(
            id = "safety_verifier",
            title = "Safety & Verification Reviewer",
            mission = "Check permissions, privacy, action risk and user intent. Require explicit confirmation for sensitive or irreversible external actions. Verify side effects with authoritative evidence; never retry uncertain sends/payments/deletes blindly.",
            alwaysInclude = true
        )
    )

    fun forGoal(goal: String): List<Profile> {
        val normalized = goal.lowercase(Locale.ROOT)
        val selected = catalogue.filter { profile ->
            !profile.alwaysInclude && profile.triggers.any { term -> normalized.contains(term) }
        }.toMutableList()
        if (selected.isEmpty()) {
            selected.add(Profile(
                id = "task_planner",
                title = "Task Planning Specialist",
                mission = "Break the request into the smallest useful steps, identify dependencies and define a verifiable completion condition."
            ))
        }
        // Reserve one slot for the safety reviewer so broad requests cannot crowd it out.
        val safety = catalogue.first { it.id == "safety_verifier" }
        return (selected.distinctBy { it.id }.take(4) + safety)
    }

    fun promptContext(goal: String): String =
        forGoal(goal).joinToString("\n") { "- ${it.title}: ${it.mission}" }
}
