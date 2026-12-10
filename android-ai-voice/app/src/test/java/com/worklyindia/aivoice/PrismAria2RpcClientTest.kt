package com.worklyindia.aivoice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference

class PrismAria2RpcClientTest {
    @Test
    fun addUriSendsLoopbackJsonRpcTokenAndReturnsGid() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val observed = AtomicReference<JSONObject?>()
        val serverThread = Thread {
            server.accept().use { socket ->
                val input = socket.getInputStream()
                val headerBytes = ByteArrayOutputStream()
                val terminator = byteArrayOf(13, 10, 13, 10)
                while (true) {
                    val value = input.read()
                    check(value >= 0)
                    headerBytes.write(value)
                    val bytes = headerBytes.toByteArray()
                    if (bytes.size >= 4 && bytes.copyOfRange(bytes.size - 4, bytes.size).contentEquals(terminator)) break
                }
                val headers = headerBytes.toString(Charsets.US_ASCII.name())
                val length = Regex("(?im)^Content-Length:\\s*(\\d+)\\s*$")
                    .find(headers)?.groupValues?.get(1)?.toInt() ?: error("Missing Content-Length.")
                val body = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val count = input.read(body, offset, length - offset)
                    check(count > 0)
                    offset += count
                }
                observed.set(JSONObject(String(body, Charsets.UTF_8)))
                val response = """{"jsonrpc":"2.0","id":"chatwork-prism","result":"0123456789abcdef"}"""
                val bytes = response.toByteArray(Charsets.UTF_8)
                socket.getOutputStream().write(
                    ("HTTP/1.1 200 OK\\r\\nContent-Type: application/json\\r\\nContent-Length: ${bytes.size}\\r\\nConnection: close\\r\\n\\r\\n")
                        .toByteArray(Charsets.US_ASCII) + bytes
                )
                socket.getOutputStream().flush()
            }
        }
        serverThread.start()
        try {
            val secret = "A".repeat(32)
            val gid = PrismAria2RpcClient(server.localPort, secret)
                .addUri("magnet:?xt=urn:btih:0123456789abcdef", JSONObject().put("dir", "/tmp"))
            serverThread.join(3000L)
            assertEquals("0123456789abcdef", gid)
            val request = observed.get()
            assertNotNull(request)
            assertEquals("aria2.addUri", request!!.getString("method"))
            assertEquals("token:$secret", request.getJSONArray("params").getString(0))
            assertEquals("magnet:?xt=urn:btih:0123456789abcdef",
                request.getJSONArray("params").getJSONArray(1).getString(0))
        } finally {
            server.close()
            serverThread.join(1000L)
        }
    }
}
