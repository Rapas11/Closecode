package com.closecode.ui.ide

import com.closecode.ui.git.GitService
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitCommitInfoTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun anOlderCommitLoadsItsOwnFilesInsteadOfTheNewestOnes() {
        val root = tmp.root
        val git = GitService(root)
        git.init().getOrThrow()
        File(root, "main.kt").writeText("fun main() {}\n")
        git.stage(listOf("main.kt")).getOrThrow()
        git.commit("first").getOrThrow()
        val first = git.history().getOrThrow().single()

        File(root, "main.kt").writeText("fun main() { println(1) }\n")
        File(root, "extra.kt").writeText("val extra = 1\n")
        git.stage(listOf("main.kt", "extra.kt")).getOrThrow()
        git.commit("second").getOrThrow()

        val info = loadGitCommitInfo(root, first.id).getOrThrow()

        assertEquals("first", info.message)
        assertEquals(listOf("main.kt"), info.files.map { it.path })
        assertEquals(1, info.added)
        assertEquals(0, info.removed)
        assertTrue(info.files.single().path != "extra.kt")
    }
}
