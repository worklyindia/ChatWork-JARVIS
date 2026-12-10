package com.worklyindia.aivoice

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Loopback-only JSON-RPC client for the per-download aria2 daemon. */
internal class PrismAria2RpcClient(
    private val port: Int,
    private val secret: String
) {
    init {
        require(port in 1..65535)
        require(secret.matches(Regex("[A-Za-z0-9_-]{32,64}")))
    }

    fun waitUntilReady(timeoutMillis: Long = 20_000L) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        var lastFailure: Throwable? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                call("aria2.getVersion")
                return
            } catch (failure: Throwable) {
                lastFailure = failure
                Thread.sleep(250L)
            }
        }
        throw IllegalStateException("The local aria2 RPC service did not become ready.", lastFailure)
    }

    fun addUri(uri: String, options: JSONObject): String {
        val result = call("aria2.addUri", JSONArray().put(JSONArray().put(uri)).put(options))
        return result.optString("result").takeIf { it.matches(Regex("[A-Fa-f0-9]{16}")) }
            ?: throw IllegalStateException("aria2 did not return a valid download ID.")
    }

    fun tellStatus(gid: String): JSONObject = call(
        "aria2.tellStatus",
        JSONArray().put(gid).put(JSONArray().apply {
            listOf("status", "totalLength", "completedLength", "downloadSpeed", "uploadSpeed",
                "connections", "numSeeders", "seeder", "bitfield", "followedBy", "errorMessage")
                .forEach { put(it) }
        })
    ).optJSONObject("result") ?: throw IllegalStateException("aria2 returned an invalid status response.")

    fun getPeers(gid: String): JSONArray =
        call("aria2.getPeers", JSONArray().put(gid)).optJSONArray("result") ?: JSONArray()

    fun forceShutdown() {
        runCatching { call("aria2.forceShutdown") }
    }

    private fun call(method: String, args: JSONArray = JSONArray()): JSONObject {
        val params = JSONArray().put("token:$secret")
        for (index in 0 until args.length()) params.put(args.get(index))
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", "chatwork-prism")
            .put("method", method)
            .put("params", params)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val connection = URL("http://127.0.0.1:$port/jsonrpc").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 2500
            connection.readTimeout = 3500
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            check(status in 200..299) { "Local aria2 RPC returned HTTP $status." }
            val json = JSONObject(response)
            check(!json.has("error")) {
                "aria2 RPC method failed: " + json.optJSONObject("error")?.optString("message").orEmpty()
            }
            return json
        } finally {
            connection.disconnect()
        }
    }
}
