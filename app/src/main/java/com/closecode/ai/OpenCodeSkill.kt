package com.closecode.ai

import java.io.File

/**
 * The one skill OpenCode gets inside CloseCode: what this phone can do.
 *
 * The file lives in the project at `.opencode/skills/closecode/SKILL.md`, the location
 * OpenCode documents for project skills. It is written once, when it is missing — a project
 * the user has already taught must never lose its lesson. The rules and command catalogue
 * come from [OpenCodePrompt], so the skill and AGENTS.md cannot drift apart.
 */
object OpenCodeSkill {

    internal const val MARKER = "<!-- closecode:skill(b46) -->"

    fun directory(project: File): File = File(project, ".opencode/skills/closecode")

    fun file(project: File): File = File(directory(project), "SKILL.md")

    fun script(): String = """
        ---
        name: closecode
        description: What the CloseCode phone app does for OpenCode — build, install, launch
          and inspect the app on the phone, drive its screen, read its own log, run static
          checks, and optionally build with a downloaded Gradle.
        ---

        $MARKER

        Everything about the phone is the `closecode` command. Run it inside the project.

        ${OpenCodePrompt.planningRule()}

        - Never bypass `needs_consent` or `needs_permission`. Ask the user to allow it in
          CloseCode → Settings → Agent permissions, then run the command again.
        - Only inspect and drive the app you just built. Never tap system install, uninstall or
          other system dialogs; ask the user to confirm.
        - Do not send project data, logs or files to external services unless the user asks.

        ## Testing the app

        ${OpenCodePrompt.testingRule()}

        ${OpenCodePrompt.commandCatalogue()}
    """.trimIndent() + "\n"

    fun install(project: File): File? {
        val file = file(project)
        if (file.isFile) {
            val existing = runCatching { file.readText() }.getOrNull() ?: return file
            if (!managed(existing)) return file
            if (existing == script()) return file
            return runCatching {
                file.writeText(script())
                file
            }.getOrNull()
        }
        if (!ensureDirectory(directory(project))) return null
        return runCatching {
            file.writeText(script())
            file
        }.getOrNull()
    }

    private fun managed(text: String): Boolean =
        text.contains(MARKER) ||
            (text.contains("name: closecode") &&
                text.contains("closecode build") &&
                text.contains("This phone has no Gradle daemon"))

    private fun ensureDirectory(directory: File): Boolean =
        directory.isDirectory || directory.mkdirs()
}
