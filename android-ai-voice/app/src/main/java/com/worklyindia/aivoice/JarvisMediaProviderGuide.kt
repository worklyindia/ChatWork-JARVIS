package com.worklyindia.aivoice

/**
 * Human-readable setup instructions for every media provider.
 * Resource IDs are provider-specific; none of these providers requires a generic ChatWork User ID.
 */
internal object JarvisMediaProviderGuide {
    data class Guide(
        val apiKeyWhere: String,
        val resourceLabel: String,
        val resourceWhere: String,
        val examples: String,
        val automatic: String,
        val extra: String = ""
    )

    fun forProvider(id: String): Guide = when (id) {
        "groq-whisper" -> Guide(
            "Groq Console → API Keys → Create API Key",
            "Whisper model ID",
            "Automatic Fetch lists Whisper models from your Groq account. If adding manually, use the model ID shown in Groq Models.",
            "whisper-large-v3-turbo  or  whisper-large-v3",
            "Automatic Fetch + Manual Add",
            "No User ID or Project ID is needed."
        )
        "deepgram-stt" -> Guide(
            "Deepgram Console → API Keys → Create API Key",
            "Nova model ID",
            "Use a model ID from Deepgram Models. The standard Nova model is selected by model ID in the transcription request.",
            "nova-3  or  nova-2",
            "Automatic model catalogue + Manual Add",
            "Project ID is only needed for project-scoped endpoints; this app's model selection does not ask for it."
        )
        "elevenlabs-stt" -> Guide(
            "ElevenLabs → Developers → API Keys",
            "Scribe model ID",
            "Scribe is a model selection, not a voice ID. Enter the model ID documented by ElevenLabs.",
            "scribe_v2  or  scribe_v2_realtime",
            "Manual Add",
            "Do not enter a Voice ID here. No User ID is needed. If API permissions block discovery, Manual Add still works."
        )
        "sarvam-stt" -> Guide(
            "Sarvam AI Dashboard → API Keys",
            "Saaras model ID",
            "Use the model name shown in Sarvam Speech-to-Text documentation.",
            "saaras:v4",
            "Built-in catalogue + Manual Add",
            "No User ID is needed."
        )
        "groq-tts" -> Guide(
            "Groq Console → API Keys → Create API Key",
            "Orpheus voice ID",
            "Choose a voice from Groq Orpheus voice options. ChatWork uses the matching English or Arabic Orpheus model automatically.",
            "autumn, diana, hannah, austin, daniel, troy (English) · abdullah, fahad, sultan, lulwa, noura, aisha (Arabic)",
            "Built-in catalogue + Manual Add",
            "Groq Orpheus supports English and Arabic, not Hindi/Gujarati. No User ID is needed."
        )
        "elevenlabs" -> Guide(
            "ElevenLabs → Developers → API Keys",
            "Voice ID",
            "Open Voice Library or My Voices → tap ⋮ on a voice → Copy Voice ID. Paste the ID, not the voice name. Automatic Fetch may need the voices_read permission.",
            "Example Voice ID: JBFqnCBsd6RMkjVDRZzb",
            "Automatic Fetch + Manual Add",
            "No User ID is needed. If you see HTTP 401 / voices_read, enable that permission or use Manual Add."
        )
        "deepgram-tts" -> Guide(
            "Deepgram Console → API Keys → Create API Key",
            "Aura model / voice ID",
            "Choose an Aura voice/model ID from Deepgram's Aura voice documentation. Paste the complete model ID.",
            "aura-2-thalia-en  or  aura-2-asteria-en",
            "Automatic model catalogue + Manual Add",
            "No User ID is needed. This is a voice/model ID, not your API key."
        )
        "sarvam" -> Guide(
            "Sarvam AI Dashboard → API Keys",
            "Bulbul speaker ID",
            "Open Sarvam Text-to-Speech → Voices and copy a Bulbul v4 speaker ID. ChatWork currently sends bulbul:v4-flash.",
            "Bulbul v4: shubh_enhi_ads, simran_en_customer",
            "Built-in catalogue + Manual Add",
            "ChatWork currently supports Bulbul v4 speaker IDs only; do not enter Bulbul v3 IDs. Choose a speaker whose language matches your speech. No User ID is needed."
        )
        "tavus" -> Guide(
            "Tavus Developer Platform → API Keys",
            "Replica ID",
            "Create or choose a replica in your Tavus dashboard. Automatic Fetch lists replicas available to your API key; otherwise copy the replica_id from the replica details.",
            "Paste the replica_id (not replica name)",
            "Automatic Fetch + Manual Add",
            "A Replica ID only selects the avatar. It does not start a live video session."
        )
        "heygen" -> Guide(
            "HeyGen LiveAvatar developer dashboard → API key settings",
            "Avatar ID",
            "Choose an avatar from your LiveAvatar account. Automatic Fetch lists available avatars; otherwise copy its avatar_id from the avatar details/API response.",
            "Paste the avatar_id (not display name)",
            "Automatic Fetch + Manual Add",
            "An Avatar ID does not create a LiveAvatar session by itself."
        )
        "simli" -> Guide(
            "Simli Dashboard → API Keys",
            "Face ID",
            "Automatic Fetch lists faces available to your Simli API key. If adding manually, copy the exact face ID from the Faces list.",
            "Paste the face id (not the face display name)",
            "Automatic Fetch + Manual Add",
            "A Face ID does not create a WebRTC session by itself."
        )
        else -> Guide("Provider dashboard → API Keys", "Resource ID", "Copy the exact resource ID from the provider dashboard or API documentation.", "Provider-specific ID", "Manual Add")
    }
}
