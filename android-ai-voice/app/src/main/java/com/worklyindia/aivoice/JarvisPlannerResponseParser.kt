package com.worklyindia.aivoice

import org.json.JSONException
import org.json.JSONObject

/**
 * Extracts and validates the one-action JSON contract returned by the cloud planner.
 * Provider prose, Markdown fences and braces inside JSON strings must not break parsing.
 */
internal object JarvisPlannerResponseParser {
    fun parse(raw: String): JSONObject {
        require(raw.isNotBlank()) { "AI planner returned an empty response." }
        val candidates = extractObjects(raw)
        for (candidate in candidates) {
            val json = try {
                JSONObject(candidate)
            } catch (_: JSONException) {
                continue
            }
            if (isValidAction(json)) return json
            // Some compatible providers wrap the actual response in a text/content field.
            for (key in listOf("content", "output", "response", "text")) {
                val nested = json.optString(key).takeIf { it.isNotBlank() } ?: continue
                runCatching { parse(nested) }.getOrNull()?.let { return it }
            }
        }
        throw IllegalArgumentException(
            "AI planner did not return a valid action JSON object (received ${raw.length} characters)."
        )
    }

    private fun isValidAction(json: JSONObject): Boolean {
        if (json.has("done")) {
            val done = json.opt("done")
            if (done !is Boolean) return false
            if (done) return true
        }
        val skill = json.opt("skill")
        val input = json.opt("input")
        return skill is String && skill.isNotBlank() && input is JSONObject
    }

    private fun extractObjects(raw: String): List<String> {
        val result = mutableListOf<String>()
        var start = -1
        var depth = 0
        var inString = false
        var escaped = false
        for (index in raw.indices) {
            val char = raw[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = index
                    depth++
                }
                '}' -> if (depth > 0) {
                    depth--
                    if (depth == 0 && start >= 0) {
                        result += raw.substring(start, index + 1)
                        start = -1
                    }
                }
            }
        }
        return result
    }
}
