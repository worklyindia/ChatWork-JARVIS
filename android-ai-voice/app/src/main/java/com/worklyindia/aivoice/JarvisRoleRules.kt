package com.worklyindia.aivoice

import android.content.Context
import android.content.Intent
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * User-editable JARVIS persona, user role and behavior rules.
 * Stored only in local SharedPreferences. No chat transcripts or raw requests are stored.
 */
object JarvisRoleRules {
    data class Rule(
        val id: String,
        val title: String,
        val instruction: String,
        val owner: String,
        val enabled: Boolean
    )

    private const val PREFS = "jarvis_roles_rules_local_v1"
    private const val DEFAULT_AI_ROLE =
        "You are JARVIS, a thoughtful, capable, practical personal AI assistant. Understand the user's intent and context; reason carefully, compare safe options, plan steps, use available tools when appropriate, and verify outcomes. Be honest about uncertainty and never claim an action succeeded unless it was verified."

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ownerKey(context: Context): String {
        val token = SecureDeviceTokenStore.readAccessToken(context) ?: return "device_local"
        return runCatching {
            val payload = token.split(".").getOrNull(1) ?: return@runCatching "device_local"
            val decoded = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
            JSONObject(decoded).optString("sub").takeIf { it.isNotBlank() } ?: "device_local"
        }.getOrDefault("device_local").replace(Regex("[^A-Za-z0-9_-]"), "_")
    }

    private fun key(context: Context, name: String) = ownerKey(context) + "_" + name

    fun aiRole(context: Context): String =
        prefs(context).getString(key(context, "ai_role"), DEFAULT_AI_ROLE).orEmpty().ifBlank { DEFAULT_AI_ROLE }

    fun userRole(context: Context): String =
        prefs(context).getString(key(context, "user_role"), "").orEmpty()

    fun setAiRole(context: Context, value: String) {
        prefs(context).edit().putString(key(context, "ai_role"), value.trim().take(5000)).apply()
    }

    fun setUserRole(context: Context, value: String) {
        prefs(context).edit().putString(key(context, "user_role"), value.trim().take(3000)).apply()
    }

    private fun readRules(context: Context): JSONArray =
        runCatching { JSONArray(prefs(context).getString(key(context, "rules"), "[]") ?: "[]") }
            .getOrElse { JSONArray() }

    private fun writeRules(context: Context, rules: JSONArray) {
        prefs(context).edit().putString(key(context, "rules"), rules.toString()).apply()
    }

    fun listRules(context: Context): List<Rule> {
        val data = readRules(context)
        return (0 until data.length()).mapNotNull { index ->
            val item = data.optJSONObject(index) ?: return@mapNotNull null
            Rule(
                id = item.optString("id"),
                title = item.optString("title", "Rule"),
                instruction = item.optString("instruction"),
                owner = item.optString("owner", "USER"),
                enabled = item.optBoolean("enabled", true)
            )
        }
    }

    fun addRule(context: Context, title: String, instruction: String, owner: String = "USER"): String? {
        val cleanTitle = title.trim().take(100)
        val cleanInstruction = instruction.trim().take(2000)
        if (cleanTitle.isBlank() || cleanInstruction.isBlank()) return null
        val data = readRules(context)
        if (data.length() >= 100) return null
        val id = java.util.UUID.randomUUID().toString()
        data.put(JSONObject().put("id", id).put("title", cleanTitle)
            .put("instruction", cleanInstruction).put("owner", if (owner == "AI") "AI" else "USER")
            .put("enabled", true))
        writeRules(context, data)
        return id
    }

    fun updateRule(context: Context, id: String, title: String, instruction: String, enabled: Boolean, owner: String): Boolean {
        val data = readRules(context)
        for (index in 0 until data.length()) {
            val item = data.optJSONObject(index) ?: continue
            if (item.optString("id") != id) continue
            item.put("title", title.trim().take(100))
            item.put("instruction", instruction.trim().take(2000))
            item.put("enabled", enabled)
            item.put("owner", if (owner == "AI") "AI" else "USER")
            writeRules(context, data)
            return true
        }
        return false
    }

    fun deleteRule(context: Context, id: String): Boolean {
        val old = readRules(context)
        val updated = JSONArray()
        var removed = false
        for (index in 0 until old.length()) {
            val item = old.optJSONObject(index) ?: continue
            if (item.optString("id") == id) removed = true else updated.put(item)
        }
        if (removed) writeRules(context, updated)
        return removed
    }

    /** Opens the role/rule editor only for an explicit voice request. */
    fun handleVoiceCommand(context: Context, request: String): String? {
        val text = request.lowercase(java.util.Locale.ROOT)
        val roleIntent = listOf("role settings", "edit role", "update role", "change role", "manage role",
            "role badlo", "role update", "apna role", "भूमिका बदल", "રોલ બદલો")
            .any { text.contains(it) }
        val ruleIntent = listOf("manage rules", "edit rules", "add rule", "delete rule", "update rule",
            "rule settings", "niyam badlo", "niyam jodo", "niyam hatao", "नियम बदल", "नियम जोड़", "नियम हट", "નિયમ બદલો")
            .any { text.contains(it) }
        if (!roleIntent && !ruleIntent) return null
        return runCatching {
            context.startActivity(Intent(context, AssistantToolsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("open_role_rules", true))
            "JARVIS Roles & Rules settings khol raha hoon. Yahan aap AI role, apna role aur rules add, edit, enable ya delete kar sakte hain."
        }.getOrElse { "Roles & Rules screen open nahi ho saka: ${it.message ?: "unknown error"}" }
    }

    /** Injected into AI prompts. User rules outrank AI persona and AI-owned rules. */
    fun promptContext(context: Context): String {
        val ai = aiRole(context)
        val user = userRole(context)
        val rules = listRules(context).filter { it.enabled }
        val userRules = rules.filter { it.owner == "USER" }
        val aiRules = rules.filter { it.owner == "AI" }
        if (ai.isBlank() && user.isBlank() && userRules.isEmpty() && aiRules.isEmpty()) return ""
        return buildString {
            append("JARVIS ROLE AND USER RULES (saved locally; apply on every turn):\n")
            if (ai.isNotBlank()) append("JARVIS AI ROLE / PERSONA:\n").append(ai).append("\n")
            if (user.isNotBlank()) append("CURRENT USER ROLE / PREFERENCES:\n").append(user).append("\n")
            if (userRules.isNotEmpty()) {
                append("USER-DEFINED RULES (highest configurable priority; follow these unless they conflict with mandatory safety/system constraints):\n")
                userRules.forEachIndexed { index, rule -> append(index + 1).append(". ").append(rule.title).append(": ").append(rule.instruction).append("\n") }
            }
            if (aiRules.isNotEmpty()) {
                append("JARVIS AI-OWNED RULES (lower priority than user rules):\n")
                aiRules.forEachIndexed { index, rule -> append(index + 1).append(". ").append(rule.title).append(": ").append(rule.instruction).append("\n") }
            }
            append("RULE MANAGEMENT: Never silently change or delete user-defined rules. The user can add, edit, enable/disable, or delete roles and rules in JARVIS Role & Rules settings. JARVIS may suggest improvements to its own role/rules, but must not claim they were saved unless the user explicitly confirms and the app persists them. Do not interpret a user role as proof of identity or legal authority.")
            append("\nBOUNDARIES: These configurable instructions cannot override platform/system safety requirements, applicable law, privacy protections, or explicit confirmation requirements for high-impact actions.")
        }
    }
}
