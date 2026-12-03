package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/** User-owned Home Assistant pairing, read test and one-shot confirmed service actions. */
class JarvisHomeAssistantSettingsActivity : Activity() {
    private lateinit var endpoint: EditText
    private lateinit var token: EditText
    private lateinit var services: EditText
    private lateinit var entity: EditText
    private lateinit var domain: EditText
    private lateinit var service: EditText
    private lateinit var payload: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 24)
        }
        root.addView(TextView(this).apply {
            text = "JARVIS · Home Assistant"
            textSize = 22f
        })
        root.addView(TextView(this).apply {
            text = "Pair only your own Home Assistant instance. HTTPS is required except for private/local LAN addresses. Tokens are encrypted with Android Keystore. Only listed services can be called."
            textSize = 14f
        })
        endpoint = field("Home Assistant URL, e.g. https://ha.example.com")
        token = field("Long-lived access token (encrypted)", secret = true)
        services = field("Allowed services, comma separated (e.g. light.turn_on,light.turn_off)")
        entity = field("Entity ID to inspect (e.g. light.living_room)")
        domain = field("Service domain (e.g. light)")
        service = field("Service name (e.g. turn_on)")
        payload = field("JSON service data (e.g. {\"entity_id\":\"light.living_room\"})")
        listOf(endpoint, token, services, entity, domain, service, payload).forEach { root.addView(it) }
        root.addView(button("Save encrypted pairing") { savePairing() })
        root.addView(button("Test connection / read entity") { readEntity() })
        root.addView(button("Discover available Home Assistant services") { discoverServices() })
        root.addView(button("Review and run one service action") { confirmServiceAction() })
        root.addView(button("Remove pairing and encrypted token") {
            AlertDialog.Builder(this)
                .setTitle("Remove Home Assistant pairing?")
                .setMessage("The saved endpoint, service allow-list and encrypted token will be removed from this device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove") { _, _ ->
                    runCatching { JarvisHomeAssistantStore.clear(this) }
                        .onSuccess { token.text?.clear(); status.text = "Home Assistant pairing removed." }
                        .onFailure { status.text = it.message ?: "Could not remove pairing." }
                }.show()
        })
        status = TextView(this).apply { textSize = 14f }
        root.addView(status)
        root.addView(button("Back") { finish() })
        setContentView(JarvisUiStyle.scrollView(this, root))
        JarvisHomeAssistantStore.load(this)?.let { saved ->
            endpoint.setText(saved.endpoint)
            services.setText(saved.allowedServices.sorted().joinToString(","))
            status.text = "Pairing found · token stored encrypted · ${saved.allowedServices.size} allowed services"
        }
    }

    private fun field(hintText: String, secret: Boolean = false) = EditText(this).apply {
        hint = hintText
        textSize = 14f
        minLines = if (hintText.startsWith("JSON")) 2 else 1
        if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        else inputType = android.text.InputType.TYPE_CLASS_TEXT
        setSingleLine(!hintText.startsWith("JSON"))
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private fun savePairing() {
        runCatching {
            val allowed = services.text.toString().split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
            JarvisHomeAssistantStore.save(this, endpoint.text.toString(), token.text.toString(), allowed)
        }.onSuccess {
            token.text?.clear()
            status.text = "Pairing saved securely. Token is encrypted on this device."
        }.onFailure { status.text = it.message ?: "Could not save Home Assistant pairing." }
    }

    private fun readEntity() {
        val connection = JarvisHomeAssistantStore.load(this)
        if (connection == null) { status.text = "Save a valid pairing first."; return }
        val entityId = entity.text.toString().trim()
        status.text = "Reading Home Assistant state…"
        Thread {
            val result = runCatching {
                JarvisHomeAssistantClient(connection.endpoint, { connection.token }, connection.allowedServices, { _, _, _ -> false })
                    .getState(entityId).body
            }
            runOnUiThread {
                status.text = result.getOrElse { "Read failed: ${it.message ?: it.javaClass.simpleName}" }.take(4_000)
            }
        }.start()
    }

    private fun discoverServices() {
        val connection = JarvisHomeAssistantStore.load(this)
        if (connection == null) { status.text = "Save a valid pairing first."; return }
        status.text = "Reading installed Home Assistant domains and services…"
        Thread({
            val result = runCatching {
                val response = JarvisHomeAssistantClient(
                    connection.endpoint, { connection.token }, connection.allowedServices,
                    { _, _, _ -> false }
                ).listServices()
                val domains = org.json.JSONArray(response.body)
                val rows = mutableListOf<String>()
                for (index in 0 until domains.length()) {
                    val domain = domains.optJSONObject(index) ?: continue
                    val name = domain.optString("domain")
                    val services = domain.optJSONObject("services") ?: continue
                    val keys = services.keys().asSequence().toList().sorted()
                    if (name.isNotBlank() && keys.isNotEmpty()) rows += "$name: ${keys.joinToString(", ")}"
                }
                require(rows.isNotEmpty()) { "Home Assistant returned no service catalogue." }
                rows.joinToString("\n").take(12_000)
            }
            runOnUiThread {
                status.text = result.fold(
                    { "Installed services (only explicitly allow-list services before use):\n$it" },
                    { "Service discovery failed: ${it.message ?: it.javaClass.simpleName}" }
                )
            }
        }, "JARVIS-ha-service-discovery").start()
    }

    private fun confirmServiceAction() {
        val connection = JarvisHomeAssistantStore.load(this)
        if (connection == null) { status.text = "Save a valid pairing first."; return }
        val domainName = domain.text.toString().trim()
        val serviceName = service.text.toString().trim()
        val data = runCatching { JSONObject(payload.text.toString()) }.getOrNull()
        if (data == null) { status.text = "Service data must be a valid JSON object."; return }
        val sensitive = domainName in setOf(
            "lock", "alarm_control_panel", "cover", "garage_door", "valve",
            "lawn_mower", "water_heater", "remote", "automation", "script", "button"
        )
        AlertDialog.Builder(this)
            .setTitle(if (sensitive) "Confirm sensitive device action" else "Confirm device action")
            .setMessage(
                "Server: ${connection.endpoint}\nService: $domainName.$serviceName\nData: ${data.toString().take(1200)}\n\nThis action will be sent once. Verify the target entity and parameters."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Run once") { _, _ ->
                status.text = "Sending approved Home Assistant action…"
                Thread {
                    val result = runCatching {
                        JarvisHomeAssistantClient(
                            connection.endpoint,
                            { connection.token },
                            connection.allowedServices,
                            { _, _, _ -> true }
                        ).callService(domainName, serviceName, data).body
                    }
                    runOnUiThread {
                        status.text = result.getOrElse { "Action failed: ${it.message ?: it.javaClass.simpleName}" }.take(4_000)
                    }
                }.start()
            }.show()
    }
}
