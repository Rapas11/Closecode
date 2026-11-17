package com.closecode.mcp

import android.content.Context
import java.security.SecureRandom

/** Owns the one loopback MCP server for the app process. */
object CloseCodeMcp {
    data class Endpoint(val port: Int, val token: String)

    private val lock = Any()
    private val random = SecureRandom()
    private var server: McpServer? = null
    private var endpoint: Endpoint? = null

    /** Starts the server if needed and returns the endpoint OpenCode should connect to. */
    fun start(context: Context): Endpoint? = synchronized(lock) {
        val current = server
        if (current != null && current.isRunning()) return endpoint
        val token = newToken()
        val started = McpServer(CloseCodeMcpHandler(context.applicationContext), token)
        val port = runCatching { started.start() }.getOrNull() ?: return null
        server = started
        endpoint = Endpoint(port, token)
        endpoint
    }

    fun stop() {
        synchronized(lock) {
            server?.stop()
            server = null
            endpoint = null
        }
    }

    private fun newToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
