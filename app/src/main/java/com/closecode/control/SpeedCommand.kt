package com.closecode.control

import com.closecode.build.GradleUserProperties
import com.google.gson.JsonObject
import java.io.File

/**
 * `closecode speed`: put a project back on the same build settings this repository uses.
 *
 * New projects get these from the start. An existing one can be reset here, and the old
 * Build 99 phone overrides are removed instead of being carried forward.
 */
object SpeedCommand {

    /** The settings the environment that builds CloseCode itself uses. */
    val ENVIRONMENT_SETTINGS: List<Pair<String, String>> = listOf(
        GradleUserProperties.ANDROIDX_KEY to "true",
        GradleUserProperties.JVMARGS_KEY to GradleUserProperties.JVMARGS_VALUE,
    )

    /** Deprecated: it rewrites old support-library dependencies on every build. */
    const val JETIFIER = "android.enableJetifier"

    data class Result(
        val path: String,
        val added: List<String>,
        val updated: List<String>,
        val removed: List<String>,
        val jetifier: Boolean,
    ) {
        val changed: Boolean get() = added.isNotEmpty() || updated.isNotEmpty() || removed.isNotEmpty()
    }

    /**
     * Writes the environment settings to the project's `gradle.properties` and removes the
     * old phone speed overrides.
     *
     * Every other line in the file is kept exactly as it is. The deprecated Jetifier line is
     * only removed when the user asks for it: a project that still uses the old support
     * library needs it.
     */
    fun apply(projectDir: File, dropJetifier: Boolean = false): Result {
        val file = File(projectDir, "gradle.properties")
        val existing = if (file.isFile) {
            runCatching { file.readLines() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val added = mutableListOf<String>()
        val updated = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val lines = existing.toMutableList()

        GradleUserProperties.LEGACY_SPEED_KEYS.forEach { key ->
            val before = lines.size
            lines.removeAll { it.trimStart().startsWith("$key=") }
            if (lines.size != before) removed += key
        }

        for ((key, value) in ENVIRONMENT_SETTINGS) {
            val wanted = "$key=$value"
            val index = lines.indexOfFirst { it.trimStart().startsWith("$key=") }
            if (index < 0) {
                lines += wanted
                added += wanted
            } else if (lines[index].trim() != wanted) {
                updated += wanted
                lines[index] = wanted
            }
        }

        var jetifier = false
        if (dropJetifier) {
            val before = lines.size
            lines.removeAll { it.trimStart().startsWith("$JETIFIER=") }
            if (lines.size != before) removed += JETIFIER
        } else {
            jetifier = lines.any { it.trimStart().startsWith("$JETIFIER=") }
        }

        if (added.isNotEmpty() || updated.isNotEmpty() || removed.isNotEmpty()) {
            file.parentFile?.mkdirs()
            file.writeText(lines.joinToString("\n", postfix = "\n"))
        }
        return Result(file.absolutePath, added, updated, removed, jetifier)
    }

    /** The answer the command and the screen both show. */
    fun report(result: Result): JsonObject = JsonObject().apply {
        addProperty("ok", true)
        addProperty("path", result.path)
        addProperty("changed", result.changed)
        add("added", com.google.gson.JsonArray().apply { result.added.forEach { add(it) } })
        add("updated", com.google.gson.JsonArray().apply { result.updated.forEach { add(it) } })
        add("removed", com.google.gson.JsonArray().apply { result.removed.forEach { add(it) } })
        addProperty(
            "message",
            when {
                !result.changed -> "This project already matches the environment build settings."
                else -> "The environment build settings were applied to ${result.path}."
            },
        )
        val notes = buildList {
            if (result.removed.isNotEmpty()) {
                add("Removed old phone speed overrides: ${result.removed.joinToString()}.")
            }
            if (result.jetifier) {
                add(
                    "$JETIFIER is deprecated and slows every build. " +
                        "Run closecode speed --drop-jetifier to remove it.",
                )
            }
        }
        if (notes.isNotEmpty()) addProperty("note", notes.joinToString(" "))
    }
}
