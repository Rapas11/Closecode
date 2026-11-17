package com.closecode.ai

import java.io.File

/**
 * AGENTS.md, the project file OpenCode always loads on its own, in every version — including
 * the pinned V2 runtime, where the newer `.opencode/skills` discovery may not fire yet.
 *
 * CloseCode seeds it with the phone's rules so the model can build, check, fix, install and
 * publish the project without being told once: the user's only tool here is talking. The
 * section is marker-stamped so a project the user or another tool has already taught keeps
 * its own text first; when our markers are missing the section is appended, and when they
 * are present only our section is replaced.
 *
 * The same object writes the app-wide charter to `$XDG_CONFIG_HOME/opencode/AGENTS.md`, which
 * OpenCode loads before every project's own instructions. That is where the portable
 * engineering rules live; the project file keeps the phone-specific commands and consent
 * rules.
 */
object OpenCodeAgentMd {

    internal val MARKER_BEGIN = "<!-- closecode:start(b43) -->"
    internal val MARKER_END = "<!-- closecode:end -->"

    fun file(project: File): File = File(project, "AGENTS.md")

    /** The phone-specific lesson written into the project's AGENTS.md. */
    fun section(): String = OpenCodePrompt.phoneRules()

    /** The general charter written once into the app's own config directory. */
    fun globalSection(): String = OpenCodePrompt.globalCharter()

    /** The global AGENTS.md OpenCode loads before every project's own instructions. */
    fun globalFile(configHome: File): File = File(OpenCodeConfig.directory(configHome), "AGENTS.md")

    /**
     * Writes or rewrites the global charter. The file lives in the app's private OpenCode
     * config directory, so it applies to every project without touching the user's storage.
     */
    fun installGlobal(configHome: File): File? {
        val file = globalFile(configHome)
        val directory = file.parentFile ?: return null
        if (!directory.isDirectory && !directory.mkdirs()) return null
        val existing = if (file.isFile) {
            runCatching { file.readText() }.getOrNull() ?: return null
        } else {
            ""
        }
        val next = merged(existing, globalSection())
        return runCatching {
            file.writeText(next)
            file
        }.getOrNull()
    }

    /** Writes or rewrites the CloseCode section. Returns the file when it exists afterwards. */
    fun install(project: File): File? {
        val file = file(project)
        val next = if (file.isFile) {
            val existing = runCatching { file.readText() }.getOrNull() ?: return null
            merged(existing, section())
        } else {
            merged("", section())
        }
        return runCatching {
            file.writeText(next)
            file
        }.getOrNull()
    }

    /**
     * The file with our section rewritten in place, or appended to the end, [section] always
     * newest. A begin with no end means our old section ran past what we can see and is
     * replaced from the begin marker on; an end with no begin is unreadable, so the new
     * lesson is simply appended — a file that was taught before never loses text.
     */
    internal fun merged(existing: String, section: String): String {
        val begin = existing.indexOf(MARKER_BEGIN)
        val end = existing.indexOf(MARKER_END)
        return when {
            begin >= 0 && end > begin ->
                existing.take(begin) + ourBlock(section) + existing.drop(end + MARKER_END.length)
            begin >= 0 -> existing.take(begin) + ourBlock(section)
            else -> appended(existing, section)
        }
    }

    private fun ourBlock(section: String) = "$MARKER_BEGIN\n$section$MARKER_END"

    private fun appended(existing: String, section: String): String {
        val base = if (existing.isNotEmpty() && !existing.endsWith("\n")) "$existing\n" else existing
        val top = if (base.isEmpty()) "" else "\n"
        return "$base$top${ourBlock(section)}\n"
    }
}
