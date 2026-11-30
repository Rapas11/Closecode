package com.closecode.device.control

import android.content.Context
import com.closecode.control.CommandEnvelope
import com.closecode.device.DeviceTools
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * Multi-app UI scripts: a small JSON step list shared by `closecode test-ui file.json`.
 * Each step maps to exactly one existing device command, so there is no second automation
 * implementation to drift from `ui tap`, `ui wait` and friends.
 */
internal object UiScript {

    fun run(
        context: Context,
        projectDir: File?,
        arguments: List<String>,
        cwd: String? = null,
        defaultPackage: String? = null,
    ): JsonObject {
        val path = arguments.firstOrNull { !it.startsWith("--") }
            ?: return CommandEnvelope.failed(
                "usage: closecode test-ui <script.json>",
                code = "usage",
            )
        val keepGoing = arguments.contains("--keep-going")
        // A script the user named belongs to the folder they are in.
        val file = com.closecode.control.CommandPaths.resolve(path, cwd)
        if (!file.isFile) {
            return CommandEnvelope.failed("Script not found: ${file.path}", code = "not_found")
        }
        val steps = runCatching {
            val root = JsonParser.parseString(file.readText())
            if (root.isJsonArray) root.asJsonArray else root.asJsonObject.getAsJsonArray("steps")
        }.getOrNull() ?: return CommandEnvelope.failed(
            "The script must be a JSON array or {\"steps\": [...]}.",
            code = "invalid_script",
        )
        val fallbackPackage = defaultPackage
            ?: projectDir?.let { DeviceTools.packageName(it, null) }
        if (steps.size() > MAX_STEPS) {
            return CommandEnvelope.failed(
                "The script has ${steps.size()} steps; the limit is $MAX_STEPS.",
                code = "script_too_large",
                remedy = "Split the script into smaller scenarios.",
            )
        }
        val results = JsonArray()
        var failed = false
        var index = 0
        val startedAt = System.currentTimeMillis()
        var previousKey: String? = null
        var repeats = 0
        for (element in steps) {
            if (System.currentTimeMillis() - startedAt > MAX_RUNTIME_MS) {
                failed = true
                results.add(failure(index, "timeout", "The script exceeded its time budget."))
                break
            }
            val step = runCatching { element.asJsonObject }.getOrNull()
            if (step == null) {
                failed = true
                results.add(failure(index, "invalid", "A step must be a JSON object."))
                if (!keepGoing) break
                index++
                continue
            }
            val action = step.string("action") ?: step.string("do") ?: ""
            val packageName = step.string("package") ?: fallbackPackage
            val stepKey = "$action|${step.string("package")}|${selector(step)}|${step.string("text")}|${step.string("key")}"
            if (stepKey == previousKey) {
                repeats++
                if (repeats >= LOOP_LIMIT) {
                    failed = true
                    results.add(failure(index, action, "Loop detected: the same step repeated $LOOP_LIMIT times."))
                    break
                }
            } else {
                previousKey = stepKey
                repeats = 1
            }
            val gate = DeviceControl.checkUiConsent(context, packageName)
            val result = gate ?: execute(context, projectDir, action, step, packageName)
            val ok = result.get("ok")?.asBoolean == true
            results.add(JsonObject().apply {
                addProperty("index", index)
                addProperty("action", action)
                addProperty("ok", ok)
                add("result", result)
            })
            if (!ok) {
                failed = true
                if (!keepGoing) break
            }
            if (action.lowercase() !in setOf("sleep", "wait-ms")) Thread.sleep(STEP_DELAY_MS)
            index++
        }
        val envelope = CommandEnvelope.of(
            ok = !failed,
            errors = if (failed) listOf("A UI step failed.") else emptyList(),
        )
        envelope.add("steps", results)
        if (failed) {
            envelope.addProperty("error", "A UI step failed.")
            envelope.addProperty("code", "ui_script_failed")
        }
        envelope.addProperty("script", file.absolutePath)
        return envelope
    }

    private const val MAX_STEPS = 500
    private const val LOOP_LIMIT = 8
    private const val STEP_DELAY_MS = 75L
    private const val MAX_RUNTIME_MS = 30 * 60 * 1000L

    private fun execute(
        context: Context,
        projectDir: File?,
        action: String,
        step: JsonObject,
        packageName: String?,
    ): JsonObject = when (action.lowercase()) {
        "launch", "open" -> DeviceTools.launch(context, projectDir, packageName)
        "stop", "kill" -> DeviceTools.stop(context, projectDir, packageName)
        "tap", "click" -> DeviceTools.ui(context, listOf("tap") + selector(step), expectedPackage = packageName)
        "wait" -> DeviceTools.ui(
            context,
            listOf("wait") + selector(step) + timeout(step) +
                if (step.boolean("gone") == true) listOf("--gone") else emptyList(),
            expectedPackage = packageName,
        )
        "assert" -> DeviceTools.ui(context, listOf("assert") + selector(step), expectedPackage = packageName)
        "type", "text" ->
            DeviceTools.ui(
                context,
                listOf("type", "--text", step.string("text").orEmpty()),
                expectedPackage = packageName,
            )
        "scroll" -> DeviceTools.ui(
            context,
            listOf("scroll", step.string("direction") ?: "down") + selector(step),
            expectedPackage = packageName,
        )
        "dump" -> DeviceTools.ui(context, listOf("dump"), expectedPackage = packageName)
        "back", "home", "recents", "notifications" ->
            DeviceTools.ui(context, listOf(action))
        "longpress", "long-press" -> DeviceTools.ui(
            context,
            listOf("longpress") + selector(step),
            expectedPackage = packageName,
        )
        "swipe" -> DeviceTools.ui(
            context,
            listOf("swipe") +
                listOf(step.long("x1"), step.long("y1"), step.long("x2"), step.long("y2"))
                    .mapNotNull { it?.toString() } +
                (step.long("duration")?.let { listOf(it.toString()) } ?: emptyList()),
            expectedPackage = packageName,
        )
        "key" -> DeviceTools.input(
            listOf("key", step.string("key") ?: "back"),
            expectedPackage = packageName,
            context = context,
        )
        "sleep", "wait-ms" -> {
            Thread.sleep(step.long("ms")?.coerceIn(0, 60_000) ?: 500)
            CommandEnvelope.of(ok = true)
        }
        else -> CommandEnvelope.failed("Unknown step action '$action'.", code = "unknown_step")
    }

    private fun selector(step: JsonObject): List<String> {
        val out = mutableListOf<String>()
        step.string("text")?.let { out += listOf("--text", it) }
        step.string("id")?.let { out += listOf("--id", it) }
        step.string("desc")?.let { out += listOf("--desc", it) }
        if (out.isEmpty()) {
            step.string("selector")?.let { out += listOf("--text", it) }
        }
        step.int("index")?.let { out += listOf("--index", it.toString()) }
        return out
    }

    private fun timeout(step: JsonObject): List<String> =
        step.long("timeout")?.let { listOf("--timeout", it.toString()) } ?: emptyList()

    private fun failure(index: Int, action: String, message: String): JsonObject =
        JsonObject().apply {
            addProperty("index", index)
            addProperty("action", action)
            addProperty("ok", false)
            add("result", CommandEnvelope.failed(message, code = "invalid_step"))
        }

    private fun JsonObject.string(key: String): String? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asString }.getOrNull()

    private fun JsonObject.boolean(key: String): Boolean? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean }.getOrNull()

    private fun JsonObject.long(key: String): Long? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asLong }.getOrNull()

    private fun JsonObject.int(key: String): Int? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asInt }.getOrNull()
}
