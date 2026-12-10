package com.closecode.ai

import java.io.File

object OpenCodeCleanup {

    internal const val MARKER_BEGIN = "<!-- closecode:start(b43) -->"
    internal const val MARKER_END = "<!-- closecode:end -->"
    internal const val SKILL_MARKER = "<!-- closecode:skill(b47) -->"

    fun globalFile(configHome: File): File =
        File(OpenCodeConfig.directory(configHome), "AGENTS.md")

    fun projectFile(project: File): File = File(project, "AGENTS.md")

    fun skillDirectory(project: File): File =
        File(project, ".opencode/skills/closecode")

    fun skillFile(project: File): File = File(skillDirectory(project), "SKILL.md")

    fun install(project: File, configHome: File) {
        removeGlobal(configHome)
        removeProject(project)
        removeSkill(project)
    }

    fun removeGlobal(configHome: File): Boolean = removeBlock(globalFile(configHome))

    fun removeProject(project: File): Boolean = removeBlock(projectFile(project))

    fun removeSkill(project: File): Boolean {
        val file = skillFile(project)
        if (!file.isFile) return false
        val existing = runCatching { file.readText() }.getOrNull() ?: return false
        if (!managedSkill(existing)) return false
        if (!file.delete()) return false
        val directory = skillDirectory(project)
        if ((directory.list()?.isEmpty() == true)) directory.delete()
        return true
    }

    internal fun managedSkill(text: String): Boolean =
        text.contains(SKILL_MARKER) ||
            (text.contains("name: closecode") &&
                text.contains("closecode build") &&
                text.contains("This phone has no Gradle daemon"))

    private fun removeBlock(file: File): Boolean {
        if (!file.isFile) return false
        val existing = runCatching { file.readText() }.getOrNull() ?: return false
        val next = withoutBlock(existing)
        if (next == existing) return false
        return runCatching {
            if (next.isBlank()) {
                file.delete()
            } else {
                file.writeText(next)
            }
            true
        }.getOrDefault(false)
    }

    internal fun withoutBlock(existing: String): String {
        val begin = existing.indexOf(MARKER_BEGIN)
        val end = existing.indexOf(MARKER_END)
        if (begin < 0) return existing
        val left = existing.take(begin)
        val right = if (end > begin) {
            existing.drop(end + MARKER_END.length)
        } else {
            ""
        }
        return when {
            left.isBlank() -> right.trimStart('\n')
            right.isBlank() -> left.trimEnd('\n') + "\n"
            else -> left.trimEnd('\n') + "\n\n" + right.trimStart('\n')
        }
    }
}
