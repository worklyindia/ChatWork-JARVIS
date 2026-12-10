package com.worklyindia.aivoice

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal object PrismHuggingFaceResolver {
    data class ModelFile(val path: String, val sizeBytes: Long, val sha256: String)

    fun listPublicFiles(repository: String, token: String? = null): List<ModelFile> {
        val repo = repository.trim()
        require(repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
            "Enter a model repository as owner/name."
        }
        val encoded = repo.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val connection = URL(
            "https://huggingface.co/api/models/$encoded/tree/main?recursive=true&expand=false&limit=1000"
        ).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "ChatWork-Android")
        token?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        return try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException(
                    if (status == 401 || status == 403 || status == 404)
                        if (token.isNullOrBlank()) "Model is private or gated. Save a Hugging Face read token in ChatWork Settings, or check the repository name."
                        else "Hugging Face rejected this token or repository access (HTTP $status)."
                    else "Hugging Face returned HTTP $status."
                )
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONArray(body)
            buildList {
                for (index in 0 until json.length()) {
                    val entry = json.optJSONObject(index) ?: continue
                    if (entry.optString("type") != "file") continue
                    val path = entry.optString("path").takeIf { it.isNotBlank() } ?: continue
                    val size = entry.optLong("size", 0L).coerceAtLeast(0L)
                    val oid = entry.optJSONObject("lfs")?.optString("oid").orEmpty()
                    val digest = oid.removePrefix("sha256:").lowercase()
                        .takeIf { it.matches(Regex("[a-f0-9]{64}")) }.orEmpty()
                    add(ModelFile(path, size, digest))
                }
            }.sortedByDescending { it.sizeBytes }.take(300)
        } finally {
            connection.disconnect()
        }
    }

    fun resolveUrl(repository: String, path: String): String {
        val repo = repository.trim()
        require(repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")))
        require(path.isNotBlank() && !path.startsWith('/') &&
            path.split('/').none { it == "." || it == ".." })
        val encodedRepo = repo.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val encodedPath = path.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        return "https://huggingface.co/$encodedRepo/resolve/main/$encodedPath"
    }
}
