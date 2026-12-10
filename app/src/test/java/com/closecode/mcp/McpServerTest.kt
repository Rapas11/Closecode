package com.closecode.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class McpServerTest {
    private val token = "test-token"
    private lateinit var server: McpServer

    @Before
    fun start() {
        server = McpServer(
            McpToolHandler { name, _ ->
                McpToolResult("""{"ok":true,"tool":"$name"}""")
            },
            token,
        )
        server.start()
    }

    @After
    fun stop() {
        server.stop()
    }

    @Test
    fun initializeReturnsToolsAndASession() {
        val reply = post(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""",
        )

        assertEquals(200, reply.code)
        assertNotNull(reply.session)
        val json = JsonParser.parseString(reply.body).asJsonObject
        val result = json.getAsJsonObject("result")
        assertEquals("2025-03-26", result.get("protocolVersion").asString)
        assertTrue(result.getAsJsonObject("capabilities").has("tools"))
        assertEquals("phone", result.getAsJsonObject("serverInfo").get("name").asString)
        assertFalse(result.get("instructions").asString.contains("closecode_"))
    }

    @Test
    fun toolsListIncludesOnlyThePhoneBridge() {
        val reply = post("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")

        assertEquals(200, reply.code)
        val tools = JsonParser.parseString(reply.body).asJsonObject
            .getAsJsonObject("result")
            .getAsJsonArray("tools")
        val names = tools.map { it.asJsonObject.get("name").asString }.toSet()
        assertTrue(names.contains("install"))
        assertTrue(names.contains("launch"))
        assertTrue(names.contains("ui_dump"))
        for (name in listOf(
            "ui_tap",
            "ui_longpress",
            "ui_key",
            "ui_swipe",
            "ui_type",
            "ui_scroll",
            "ui_wait",
            "ui_assert",
            "screenshot",
            "logcat",
        )) {
            assertTrue("tools/list should include [$name]", names.contains(name))
        }
        for (name in listOf("build", "check", "test", "run", "apps_list", "doctor")) {
            assertFalse("tools/list should not include [$name]", names.contains(name))
        }
    }

    @Test
    fun aToolCallReturnsTextAndStructuredContent() {
        val reply = post(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"install","arguments":{}}}""",
        )

        assertEquals(200, reply.code)
        val result = JsonParser.parseString(reply.body).asJsonObject.getAsJsonObject("result")
        assertFalse(result.get("isError").asBoolean)
        assertEquals(
            "install",
            result.getAsJsonObject("structuredContent").get("tool").asString,
        )
        assertEquals(
            "text",
            result.getAsJsonArray("content")[0].asJsonObject.get("type").asString,
        )
    }

    @Test
    fun anUnknownToolIsAnError() {
        val reply = post(
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"nope","arguments":{}}}""",
        )

        assertEquals(200, reply.code)
        val json = JsonParser.parseString(reply.body).asJsonObject
        assertTrue(json.has("error"))
        assertEquals(-32602, json.getAsJsonObject("error").get("code").asInt)
    }

    @Test
    fun aMissingBearerTokenIsRejected() {
        val reply = post("""{"jsonrpc":"2.0","id":5,"method":"ping"}""", token = "")

        assertEquals(401, reply.code)
    }

    @Test
    fun aForeignOriginIsRejected() {
        val reply = postRaw(
            """{"jsonrpc":"2.0","id":6,"method":"ping"}""",
            "Origin: https://evil.example\r\n",
        )

        assertEquals(403, reply.code)
    }

    @Test
    fun aLoopbackOriginIsAccepted() {
        val reply = postRaw(
            """{"jsonrpc":"2.0","id":7,"method":"ping"}""",
            "Origin: http://127.0.0.1:4096\r\n",
        )

        assertEquals(200, reply.code)
    }

    @Test
    fun anUnsupportedProtocolVersionIsRejected() {
        val reply = post(
            """{"jsonrpc":"2.0","id":8,"method":"ping"}""",
            extra = mapOf("MCP-Protocol-Version" to "1999-01-01"),
        )

        assertEquals(400, reply.code)
    }

    @Test
    fun getIsNotTheMcpTransport() {
        val connection = URL("http://127.0.0.1:${server.port}/mcp").openConnection()
            as HttpURLConnection
        connection.requestMethod = "GET"
        connection.setRequestProperty("Authorization", "Bearer $token")

        assertEquals(405, connection.responseCode)
    }

    private fun post(
        body: String,
        token: String = this.token,
        extra: Map<String, String> = emptyMap(),
    ): Reply {
        val connection = URL("http://127.0.0.1:${server.port}/mcp").openConnection()
            as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        if (token.isNotEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer $token")
        }
        for ((key, value) in extra) connection.setRequestProperty(key, value)
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        return Reply(code, text, connection.getHeaderField("Mcp-Session-Id"))
    }

    private fun postRaw(body: String, extraHeaders: String): Reply {
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 5_000
            val bytes = body.toByteArray(Charsets.UTF_8)
            val request = "POST /mcp HTTP/1.1\r\n" +
                "Host: 127.0.0.1\r\n" +
                "Authorization: Bearer $token\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                extraHeaders +
                "\r\n"
            val output = socket.getOutputStream()
            output.write(request.toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.flush()
            val text = socket.getInputStream().bufferedReader().use { it.readText() }
            val code = text.lineSequence().first().split(' ')[1].toInt()
            return Reply(code, text.substringAfter("\r\n\r\n"), null)
        }
    }

    private data class Reply(val code: Int, val body: String, val session: String?)
}
