package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Resolves a user-spoken friendly entity name against the paired HA instance.
 * Writes are never executed until the exact resolved entity and service are
 * shown to the user and explicitly confirmed.
 */
class JarvisHomeAssistantVoiceActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            textSize = 17f
            setPadding(28, 36, 28, 36)
            text = "Resolving Smart Home device…"
        }
        setContentView(status)

        val requestedTarget = intent.getStringExtra(EXTRA_ENTITY).orEmpty().trim()
        val requestedOperation = intent.getStringExtra(EXTRA_OPERATION).orEmpty()
        if (requestedTarget.isBlank() || requestedTarget.length > 120 ||
            !requestedOperation.matches(Regex("[a-z_]{2,24}"))
        ) {
            status.text = "Smart Home command is invalid. No action was performed."
            return
        }
        val connection = JarvisHomeAssistantStore.load(this)
        if (connection == null) {
            status.text = "Home Assistant is not paired. Open Assistant Tools → Home Assistant first."
            return
        }
        Thread({
            val resolution = runCatching {
                val client = JarvisHomeAssistantClient(
                    baseEndpoint = connection.endpoint,
                    accessToken = { connection.token },
                    allowedServices = connection.allowedServices,
                    confirmSensitiveWrite = { _, _, _ -> false }
                )
                val response = client.listStates()
                require(response.statusCode in 200..299) { "Home Assistant entity lookup failed (HTTP ${response.statusCode})." }
                val entities = JSONArray(response.body)
                val resolved = resolveEntity(entities, requestedTarget)
                    ?: error("No unique Home Assistant device matched '$requestedTarget'. Try its exact device name.")
                val domain = resolved.optString("entity_id").substringBefore('.')
                val service = serviceFor(domain, requestedOperation)
                    ?: error("The requested operation is not supported for the matched $domain device.")
                require("$domain.$service" in connection.allowedServices) {
                    "The $domain.$service service is not in your Home Assistant allow-list."
                }
                Triple(resolved.optString("entity_id"), domain, service)
            }
            runOnUiThread {
                resolution.fold(
                    onSuccess = { (entityId, domain, service) -> showConfirmation(connection, entityId, domain, service) },
                    onFailure = { status.text = "No action performed: " + (it.message ?: "Device resolution failed.") }
                )
            }
        }, "JARVIS-ha-resolve").start()
    }

    private fun showConfirmation(
        connection: JarvisHomeAssistantStore.Connection,
        entityId: String,
        domain: String,
        service: String
    ) {
        status.text = "Device found: $entityId"
        AlertDialog.Builder(this)
            .setTitle("Confirm Smart Home action")
            .setMessage("Run $domain.$service for $entityId?")
            .setNegativeButton("Cancel") { _, _ ->
                status.text = "Cancelled. No action was performed."
                finishAfterDelay()
            }
            .setPositiveButton("Confirm and run") { _, _ -> runConfirmed(connection, entityId, domain, service) }
            .setOnCancelListener {
                status.text = "Cancelled. No action was performed."
                finishAfterDelay()
            }
            .show()
    }

    private fun runConfirmed(
        connection: JarvisHomeAssistantStore.Connection,
        entityId: String,
        domain: String,
        service: String
    ) {
        status.text = "Running $domain.$service for $entityId…"
        Thread({
            val result = runCatching {
                JarvisHomeAssistantClient(
                    baseEndpoint = connection.endpoint,
                    accessToken = { connection.token },
                    allowedServices = connection.allowedServices,
                    confirmSensitiveWrite = { _, _, _ -> true }
                ).callService(domain, service, JSONObject().put("entity_id", entityId))
            }
            runOnUiThread {
                status.text = result.fold(
                    { "Home Assistant response received for $entityId (HTTP ${it.statusCode})." },
                    { "Home Assistant action failed: " + (it.message ?: "Unknown error") }
                )
            }
        }, "JARVIS-home-assistant-write").start()
    }

    private fun resolveEntity(states: JSONArray, target: String): JSONObject? {
        val wanted = normalize(target)
        val wantedTokens = wanted.split(' ').filter { it.isNotBlank() }.toSet()
        if (wantedTokens.isEmpty()) return null
        val matches = (0 until states.length()).mapNotNull { index ->
            val state = states.optJSONObject(index) ?: return@mapNotNull null
            val attributes = state.optJSONObject("attributes") ?: JSONObject()
            val candidates = mutableListOf(
                state.optString("entity_id"),
                attributes.optString("friendly_name")
            )
            val aliases = attributes.optJSONArray("aliases") ?: JSONArray()
            for (aliasIndex in 0 until aliases.length()) {
                aliases.optString(aliasIndex).takeIf { it.isNotBlank() }?.let { candidates.add(it) }
            }
            val matched = candidates.any { candidate ->
                val normalized = normalize(candidate)
                val tokens = normalized.split(' ').filter { it.isNotBlank() }.toSet()
                normalized == wanted ||
                    (wantedTokens.size >= 2 && tokens.containsAll(wantedTokens))
            }
            state.takeIf { matched }
        }
        // Ambiguous friendly names are rejected; never choose the first device.
        return matches.distinctBy { it.optString("entity_id") }.singleOrNull()
    }

    private fun serviceFor(domain: String, operation: String): String? = when (operation) {
        "turn_on" -> if (domain in setOf("light", "switch", "fan", "input_boolean", "media_player", "humidifier", "siren", "climate", "water_heater", "remote", "automation", "scene", "script")) "turn_on" else null
        "turn_off" -> if (domain in setOf("light", "switch", "fan", "input_boolean", "media_player", "humidifier", "siren", "climate", "water_heater", "remote", "automation")) "turn_off" else null
        "toggle" -> if (domain in setOf("light", "switch", "fan", "input_boolean")) "toggle" else null
        "lock" -> if (domain == "lock") "lock" else null
        "unlock" -> if (domain == "lock") "unlock" else null
        "open" -> when (domain) { "cover" -> "open_cover"; "valve" -> "open_valve"; else -> null }
        "close" -> when (domain) { "cover" -> "close_cover"; "valve" -> "close_valve"; else -> null }
        "pause" -> if (domain == "media_player") "media_pause" else if (domain == "vacuum") "pause" else null
        "play" -> if (domain == "media_player") "media_play" else null
        "start" -> when (domain) { "vacuum" -> "start"; "lawn_mower" -> "start_mowing"; else -> null }
        "stop" -> when (domain) { "vacuum" -> "stop"; "lawn_mower" -> "stop_mowing"; else -> null }
        "dock" -> when (domain) { "vacuum" -> "return_to_base"; "lawn_mower" -> "dock"; else -> null }
        "press" -> if (domain == "button") "press" else null
        "activate" -> if (domain == "scene") "turn_on" else null
        "run" -> if (domain == "script") "turn_on" else null
        "trigger" -> if (domain == "automation") "trigger" else null
        "arm" -> if (domain == "alarm_control_panel") "alarm_arm_away" else null
        "disarm" -> if (domain == "alarm_control_panel") "alarm_disarm" else null
        "resume" -> if (domain == "vacuum") "start" else if (domain == "media_player") "media_play" else null
        else -> null
    }

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        // Normalize common Hindi/Gujarati device and room words to stable
        // English tokens so spoken aliases can match HA friendly names.
        .replace("બેડરૂમની", "bedroom").replace("બેડરૂમનો", "bedroom").replace("બેડરૂમનું", "bedroom").replace("બેડરૂમ", "bedroom")
        .replace("શયનખંડ", "bedroom").replace("बेडरूम", "bedroom")
        .replace("રસોડાની", "kitchen").replace("રસોડાનો", "kitchen").replace("રસોડાનું", "kitchen").replace("રસોડું", "kitchen").replace("रसोई", "kitchen")
        .replace("હોલની", "living room").replace("હોલનો", "living room").replace("હોલનું", "living room").replace("હોલ", "living room").replace("बैठक", "living room")
        .replace("લાઇટ", "light").replace("બલ્બ", "light").replace("બત્તી", "light").replace("દિવો", "light").replace("लाइट", "light").replace("बल्ब", "light").replace("lamp", "light").replace("bulb", "light")
        .replace("પંખો", "fan").replace("પંખા", "fan").replace("પંખો", "fan").replace("पंखा", "fan")
        .replace("સ્વિચ", "switch").replace("स्विच", "switch")
        .replace("પડદો", "curtain").replace("पर्दा", "curtain")
        .replace("દરવાજો", "door").replace("दरवाज़ा", "door").replace("दरवाजा", "door")
        .replace("તાળું", "lock").replace("ताला", "lock")
        .replace("એસી", "ac").replace("एसी", "ac").replace("ટીવી", "tv").replace("टीवी", "tv")
        .replace("अलार्म", "alarm").replace("એલાર્મ", "alarm")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .split(' ').filter { it.isNotBlank() && it !in setOf(
            "the", "my", "please", "मेरी", "મારું", "की", "का", "के", "में", "पर",
            "ની", "નો", "નું", "ના", "માં", "પર"
        ) }
        .joinToString(" ")

    private fun finishAfterDelay() {
        status.postDelayed({ finish() }, 900L)
    }

    companion object {
        const val EXTRA_ENTITY = "jarvis_ha_entity"
        const val EXTRA_OPERATION = "jarvis_ha_operation"
    }
}
