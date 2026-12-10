package com.closecode.mcp

import android.content.Context
import com.closecode.ai.OpenCode
import com.closecode.control.CloseCodeControl
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

/** The answer a tool call sends back to the MCP client. */
data class McpToolResult(val text: String, val isError: Boolean = false)

/** The server and its tests only need this; the real one talks to the control socket. */
fun interface McpToolHandler {
    fun call(name: String, arguments: JsonObject): McpToolResult
}

/**
 * The small, stable set of phone operations the agent may call over MCP.
 *
 * Every tool maps to one existing device command. `args` is deliberately generic: the
 * command owns its own parsing.
 */
object McpTools {
    data class Tool(
        val name: String,
        val description: String,
        val command: String,
        val fixedArgs: List<String> = emptyList(),
    ) {
        val inputSchema: JsonObject = schema()
    }

    val all: List<Tool> = listOf(
        Tool("install", "Install the newest built APK. Always ask the user first.", "install"),
        Tool("launch", "Launch the project app. Always ask the user first.", "launch"),
        Tool(
            "ui_dump",
            "Dump the current UI hierarchy. Always ask the user first.",
            "ui",
            listOf("dump"),
        ),
        Tool(
            "ui_assert",
            "Assert that a UI node exists. Put --text, --id or --desc selectors in args. " +
                "Always ask the user first.",
            "ui",
            listOf("assert"),
        ),
        Tool(
            "ui_tap",
            "Tap a visible node. Put --text, --id or --desc selectors in args, or --x X --y Y. " +
                "Works with the project app and opens it when needed. Always ask the user first.",
            "ui",
            listOf("tap"),
        ),
        Tool(
            "ui_longpress",
            "Long-press a visible node. Put --text, --id or --desc selectors in args, or " +
                "--x X --y Y. Always ask the user first.",
            "ui",
            listOf("longpress"),
        ),
        Tool(
            "ui_key",
            "Press Back, Home, Recents or Notifications. Put back|home|recents|notifications " +
                "in args. Always ask the user first.",
            "input",
            listOf("key"),
        ),
        Tool(
            "ui_swipe",
            "Swipe across the screen. Put X1 Y1 X2 Y2 and an optional duration in milliseconds " +
                "in args. Always ask the user first.",
            "ui",
            listOf("swipe"),
        ),
        Tool(
            "ui_type",
            "Type into the focused text field. Put --text and the text in args. Always ask " +
                "the user first.",
            "ui",
            listOf("type"),
        ),
        Tool(
            "ui_scroll",
            "Scroll a screen or a node. Put up|down|left|right in args, then optional " +
                "--text/--id/--desc selectors. Always ask the user first.",
            "ui",
            listOf("scroll"),
        ),
        Tool(
            "ui_wait",
            "Wait for a node to appear or disappear. Put --text/--id/--desc and optional " +
                "--timeout/--gone in args. Always ask the user first.",
            "ui",
            listOf("wait"),
        ),
        Tool(
            "screenshot",
            "Capture the screen to a private file for ten minutes. No path argument is needed. " +
                "Always ask the user first.",
            "screenshot",
        ),
        Tool("logcat", "Read the app's own filtered log. Read-only.", "logcat"),
    )

    private val byName: Map<String, Tool> = all.associateBy { it.name }

    fun find(name: String): Tool? = byName[name]

    fun listJson(): JsonArray = JsonArray().apply {
        for (tool in all) {
            add(JsonObject().apply {
                addProperty("name", tool.name)
                addProperty("description", tool.description)
                add("inputSchema", tool.inputSchema)
            })
        }
    }

    private fun schema(): JsonObject {
        val args = JsonObject().apply {
            addProperty("type", "array")
            addProperty("description", "Extra arguments passed to the phone command.")
            add("items", JsonObject().apply { addProperty("type", "string") })
        }
        val cwd = JsonObject().apply {
            addProperty("type", "string")
            addProperty("description", "Project directory. Defaults to the open project.")
        }
        return JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                add("args", args)
                add("cwd", cwd)
            })
            addProperty("additionalProperties", false)
        }
    }
}

/** The production handler: forwards one tool call to the already-authenticated control socket. */
class PhoneMcpHandler(context: Context) : McpToolHandler {
    private val app = context.applicationContext

    override fun call(name: String, arguments: JsonObject): McpToolResult {
        val tool = McpTools.find(name)
            ?: return McpToolResult("Unknown phone tool: $name", isError = true)
        val port = CloseCodeControl.controlPort(app)
            ?: return McpToolResult("Phone bridge is not running.", isError = true)
        val token = CloseCodeControl.controlToken(app)
            ?: return McpToolResult("Phone bridge token is not available.", isError = true)
        val cwd = runCatching { arguments.get("cwd")?.asString }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: OpenCode.state.value.projectDirectory
        val extra = runCatching {
            arguments.getAsJsonArray("args")?.mapNotNull {
                runCatching { it.asString }.getOrNull()
            }.orEmpty()
        }.getOrDefault(emptyList())
        val request = JsonObject().apply {
            addProperty("token", token)
            addProperty("command", tool.command)
            if (cwd.isNotBlank()) addProperty("cwd", cwd)
            add("args", JsonArray().apply {
                tool.fixedArgs.forEach { add(it) }
                extra.forEach { add(it) }
            })
        }
        return runCatching { send(port, request) }
            .getOrElse { McpToolResult("Phone bridge failed: ${it.message}", isError = true) }
    }

    private fun send(port: Int, request: JsonObject): McpToolResult {
        Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
            socket.soTimeout = 0
            val writer = BufferedWriter(
                OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8),
            )
            writer.write(request.toString())
            writer.newLine()
            writer.flush()
            val reader = BufferedReader(
                InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8),
            )
            var last: JsonObject? = null
            var exit = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.startsWith("__CLOSECODE_EXIT__")) {
                    exit = line.removePrefix("__CLOSECODE_EXIT__")
                        .removeSuffix("__")
                        .trim()
                        .toIntOrNull()
                        ?: 1
                    break
                }
                runCatching { JsonParser.parseString(line) as? JsonObject }
                    .getOrNull()
                    ?.let { last = it }
            }
            val result = last
                ?: return McpToolResult("Phone bridge returned no result.", isError = true)
            val ok = result.get("ok")?.takeIf { !it.isJsonNull }?.asBoolean ?: (exit == 0)
            return McpToolResult(result.toString(), isError = !ok || exit != 0)
        }
    }
}
