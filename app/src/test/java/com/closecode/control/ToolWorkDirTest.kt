package com.closecode.control

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolWorkDirTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theCallerFolderWinsWhenItExists() {
        val cwd = tmp.newFolder("project")
        val fallback = tmp.newFolder("fallback")

        assertEquals(cwd, CloseCodeControl.toolWorkDir(cwd.absolutePath, fallback))
    }

    @Test
    fun aMissingCallerFolderFallsBackToTheToolWorkFolder() {
        val fallback = tmp.newFolder("fallback")

        assertEquals(
            fallback,
            CloseCodeControl.toolWorkDir(File(tmp.root, "missing").absolutePath, fallback),
        )
    }

    @Test
    fun aBlankFolderFallsBackToo() {
        val fallback = tmp.newFolder("fallback")

        assertEquals(fallback, CloseCodeControl.toolWorkDir("  ", fallback))
    }
}
