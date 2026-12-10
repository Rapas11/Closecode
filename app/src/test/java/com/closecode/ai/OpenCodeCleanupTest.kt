package com.closecode.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OpenCodeCleanupTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theGlobalBlockIsRemovedAndUserTextIsKept() {
        val configHome = tmp.newFolder("config")
        val file = OpenCodeCleanup.globalFile(configHome)
        file.parentFile?.mkdirs()
        file.writeText(
            "keep before\n\n" +
                "${OpenCodeCleanup.MARKER_BEGIN}\nold instructions\n" +
                "${OpenCodeCleanup.MARKER_END}\n\nkeep after\n",
        )

        assertTrue(OpenCodeCleanup.removeGlobal(configHome))
        assertEquals("keep before\n\nkeep after\n", file.readText())
    }

    @Test
    fun anAgentsFileWithOnlyTheOldBlockIsDeleted() {
        val project = tmp.newFolder("project")
        val file = OpenCodeCleanup.projectFile(project)
        file.writeText(
            "${OpenCodeCleanup.MARKER_BEGIN}\nold instructions\n" +
                "${OpenCodeCleanup.MARKER_END}\n",
        )

        assertTrue(OpenCodeCleanup.removeProject(project))
        assertFalse(file.exists())
    }

    @Test
    fun anUnmanagedAgentsFileIsUntouched() {
        val project = tmp.newFolder("project")
        val file = OpenCodeCleanup.projectFile(project)
        file.writeText("# My project\n\nUse the normal Gradle wrapper.\n")

        assertFalse(OpenCodeCleanup.removeProject(project))
        assertEquals("# My project\n\nUse the normal Gradle wrapper.\n", file.readText())
    }

    @Test
    fun theManagedSkillIsRemoved() {
        val project = tmp.newFolder("project")
        val file = OpenCodeCleanup.skillFile(project)
        file.parentFile?.mkdirs()
        file.writeText("${OpenCodeCleanup.SKILL_MARKER}\nname: closecode\n")

        assertTrue(OpenCodeCleanup.removeSkill(project))
        assertFalse(file.exists())
        assertFalse(OpenCodeCleanup.skillDirectory(project).exists())
    }

    @Test
    fun aUserSkillWithTheCloseCodeNameIsKept() {
        val project = tmp.newFolder("project")
        val file = OpenCodeCleanup.skillFile(project)
        file.parentFile?.mkdirs()
        file.writeText("---\nname: closecode\n---\nmy own notes\n")

        assertFalse(OpenCodeCleanup.removeSkill(project))
        assertTrue(file.isFile)
    }
}
