package com.closecode.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * A deliberately small MCP endpoint.
 *
 * It speaks the JSON-RPC subset OpenCode needs (`initialize`, `tools/list`, `tools/call`) over
 * Streamable HTTP. It binds to loopback only and requires a per-process bearer token; it is not
 * a general-purpose web server.
 */
class McpServer(
    private val handler: McpToolHandler,
    private val token: String,
) {
    private val lock = Any()
    private val random = SecureRandom()
    private val sessions = AtomicInteger()
    @Volatile private var running = false
    private var server: ServerSocket? = null
    private var acceptThread: Thread? = null

    val port: Int
        get() = synchronized(lock) { server?.localPort ?: 0 }

    fun isRunning(): Boolean = running

    fun start(): Int = synchronized(lock) {
        if (running) return port
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = socket
        running = true
        acceptThread = Thread({ acceptLoop(socket) }, "closecode-mcp-accept").apply {
            isDaemon = true
            start()
        }
        socket.localPort
    }

    fun stop() {
        synchronized(lock) {
            running = false
            runCatching { server?.close() }
            server = null
            acceptThread?.interrupt()
            acceptThread = null
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            Thread({ handle(client) }, "closecode-mcp-client").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 30_000
            val input = socket.getInputStream()
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 3) return respond(socket, 400, "bad request")
            val method = parts[0]
            val path = parts[1].substringBefore('?')
            val headers = readHeaders(input) ?: return respond(socket, 400, "bad headers")
            if (path != "/mcp") return respond(socket, 404, "not found")
            if (!authorized(headers)) {
                return respond(socket, 401, "unauthorized", mapOf("WWW-Authenticate" to "Bearer"))
            }
            if (!originAllowed(headers)) return respond(socket, 403, "forbidden origin")
            val version = headers["mcp-protocol-version"]
            if (version != null && version !in SUPPORTED_VERSIONS) {
                return respond(socket, 400, "unsupported protocol version")
            }
            if (method != "POST") {
                return respond(socket, 405, "method not allowed", mapOf("Allow" to "POST"))
            }
            val length = headers["content-length"]?.toIntOrNull()
                ?: return respond(socket, 411, "length required")
            if (length < 0) return respond(socket, 400, "invalid length")
            if (length > MAX_BODY) return respond(socket, 413, "request too large")
            val type = headers["content-type"].orEmpty()
            if (!type.startsWith("application/json")) {
                return respond(socket, 415, "application/json required")
            }
            val body = readBody(input, length) ?: return respond(socket, 400, "short body")
            val reply = dispatch(body, headers["mcp-session-id"])
            respond(socket, reply.status, reply.body, reply.headers)
        }
    }

    private fun dispatch(body: String, sessionId: String?): Reply {
        val json = runCatching { JsonParser.parseString(body) as? JsonObject }.getOrNull()
            ?: return Reply.json(error(null, -32700, "Parse error"))
        val id = json.get("id")
        val method = runCatching { json.get("method")?.asString }.getOrNull()
            ?: return Reply.json(error(id, -32600, "Invalid request"))
        if (id == null) {
            // A notification: initialized is the only one we need, and none get a body.
            return Reply(202, null, emptyMap())
        }
        val params = json.get("params") as? JsonObject
        return when (method) {
            "initialize" -> {
                val requested = runCatching { params?.get("protocolVersion")?.asString }.getOrNull()
                val protocol = requested?.takeIf { it in SUPPORTED_VERSIONS } ?: DEFAULT_VERSION
                val session = sessionId?.takeIf { it.isNotBlank() } ?: newSession()
                val result = JsonObject().apply {
                    addProperty("protocolVersion", protocol)
                    add("capabilities", JsonObject().apply {
                        add("tools", JsonObject())
                    })
                    add("serverInfo", JsonObject().apply {
                        addProperty("name", "closecode")
                        addProperty("version", "0.99")
                    })
                    addProperty(
                        "instructions",
                        "CloseCode project tools for a phone IDE. closecode_describe, logcat, " +
                            "apps_list and apps_info are read-only. Ask the user before run, " +
                            "install, launch, app control, UI driving or screenshot tools. UI " +
                            "tools: ui_dump, ui_tap, ui_back, ui_swipe, ui_type, ui_scroll, " +
                            "ui_wait, ui_assert. Pass selectors as args, for example " +
                            "[\"--text\",\"Sign in\"], and put the target app in the " +
                            "package argument.",
                    )
                }
                Reply(200, result(id, result), mapOf("Mcp-Session-Id" to session))
            }
            "ping" -> Reply.json(result(id, JsonObject()))
            "tools/list" -> Reply.json(result(id, JsonObject().apply {
                add("tools", McpTools.listJson())
            }))
            "tools/call" -> {
                val name = runCatching { params?.get("name")?.asString }.getOrNull()
                    ?: return Reply.json(error(id, -32602, "Missing tool name"))
                if (McpTools.find(name) == null) {
                    return Reply.json(error(id, -32602, "Unknown tool: $name"))
                }
                val arguments = params?.get("arguments") as? JsonObject ?: JsonObject()
                val called = runCatching { handler.call(name, arguments) }
                    .getOrElse { McpToolResult("Tool failed: ${it.message}", isError = true) }
                Reply.json(result(id, toolResult(called)))
            }
            "resources/list" -> Reply.json(result(id, JsonObject().apply {
                add("resources", JsonArray())
            }))
            "prompts/list" -> Reply.json(result(id, JsonObject().apply {
                add("prompts", JsonArray())
            }))
            else -> Reply.json(error(id, -32601, "Method not found: $method"))
        }
    }

    private fun toolResult(called: McpToolResult): JsonObject = JsonObject().apply {
        add("content", JsonArray().apply {
            add(JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", called.text)
            })
        })
        addProperty("isError", called.isError)
        runCatching { JsonParser.parseString(called.text) as? JsonObject }
            .getOrNull()
            ?.let { add("structuredContent", it) }
    }

    private fun result(id: JsonElement?, result: JsonObject): String =
        JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            if (id != null) add("id", id) else add("id", com.google.gson.JsonNull.INSTANCE)
            add("result", result)
        }.toString()

    private fun error(id: JsonElement?, code: Int, message: String): String =
        JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            if (id != null) add("id", id) else add("id", com.google.gson.JsonNull.INSTANCE)
            add("error", JsonObject().apply {
                addProperty("code", code)
                addProperty("message", message)
            })
        }.toString()

    private fun authorized(headers: Map<String, String>): Boolean {
        val supplied = headers["authorization"].orEmpty()
        val expected = "Bearer $token"
        if (token.isEmpty()) return false
        return MessageDigest.isEqual(
            supplied.toByteArray(StandardCharsets.UTF_8),
            expected.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun originAllowed(headers: Map<String, String>): Boolean {
        val origin = headers["origin"] ?: return true
        return origin.startsWith("http://127.0.0.1:") ||
            origin.startsWith("http://localhost:") ||
            origin.startsWith("https://localhost:")
    }

    private fun newSession(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        sessions.incrementAndGet()
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun respond(
        socket: Socket,
        status: Int,
        body: String?,
        extra: Map<String, String> = emptyMap(),
    ) {
        val bytes = body?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
        val head = StringBuilder()
            .append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
            .append("Content-Type: application/json\r\n")
            .append("Content-Length: ").append(bytes.size).append("\r\n")
            .append("Connection: close\r\n")
        for ((key, value) in extra) head.append(key).append(": ").append(value).append("\r\n")
        head.append("\r\n")
        runCatching {
            socket.getOutputStream().write(head.toString().toByteArray(StandardCharsets.UTF_8))
            if (bytes.isNotEmpty()) socket.getOutputStream().write(bytes)
            socket.getOutputStream().flush()
        }
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        411 -> "Length Required"
        413 -> "Payload Too Large"
        415 -> "Unsupported Media Type"
        else -> "Error"
    }

    private fun readHeaders(input: InputStream): Map<String, String>? {
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) return headers
            val colon = line.indexOf(':')
            if (colon <= 0) return null
            headers[line.substring(0, colon).trim().lowercase()] =
                line.substring(colon + 1).trim()
        }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) return if (out.size() == 0) null else out.toString("UTF-8")
            if (byte == '\n'.code) break
            if (byte != '\r'.code) out.write(byte)
            if (out.size() > MAX_LINE) return null
        }
        return out.toString("UTF-8")
    }

    private fun readBody(input: InputStream, length: Int): String? {
        if (length == 0) return ""
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(bytes, offset, length - offset)
            if (read < 0) return null
            offset += read
        }
        return String(bytes, StandardCharsets.UTF_8)
    }

    private data class Reply(
        val status: Int,
        val body: String?,
        val headers: Map<String, String>,
    ) {
        companion object {
            fun json(body: String): Reply = Reply(200, body, emptyMap())
        }
    }

    companion object {
        private const val MAX_LINE = 8192
        private const val MAX_BODY = 1024 * 1024
        private const val DEFAULT_VERSION = "2025-03-26"
        private val SUPPORTED_VERSIONS = setOf("2025-03-26", "2025-06-18")
    }
}
