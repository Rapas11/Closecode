package com.closecode.ui.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GitScopeTest {

    private val root = File("/tmp/closecode-scope/app")

    @Test
    fun aFileInsideTheRepositoryBelongs() {
        assertTrue(GitScope.isInside(root, "app/src/main/Main.kt"))
        assertTrue(GitScope.isInside(root, "README.md"))
        assertTrue(GitScope.isInside(root, ""))
    }

    @Test
    fun aPathThatLeavesTheRepositoryDoesNotBelong() {
        assertFalse(GitScope.isInside(root, "../other-project/Main.kt"))
        assertFalse(GitScope.isInside(root, "/etc/passwd"))
        assertFalse(GitScope.isInside(root, "app/../../other/Main.kt"))
    }

    @Test
    fun onlyTheChangesInsideTheRepositorySurvive() {
        val snapshot = GitSnapshot(
            branch = "main",
            detached = false,
            hasCommits = true,
            ahead = 0,
            behind = 0,
            staged = listOf(GitChange("app/Main.kt", true, GitChangeKind.Modified)),
            unstaged = listOf(
                GitChange("../other-project/Main.kt", false, GitChangeKind.Modified),
                GitChange("app/Other.kt", false, GitChangeKind.Modified),
            ),
            untracked = listOf(GitChange("/tmp/elsewhere.txt", false, GitChangeKind.Added)),
            conflicts = listOf("app/src/Conflict.kt", "../other/Conflict.kt"),
        )
        val scoped = GitScope.scoped(root, snapshot)
        assertEquals(listOf("app/Main.kt"), scoped.staged.map { it.path })
        assertEquals(listOf("app/Other.kt"), scoped.unstaged.map { it.path })
        assertEquals(emptyList<String>(), scoped.untracked.map { it.path })
        assertEquals(listOf("app/src/Conflict.kt"), scoped.conflicts)
        // The branch and the counters describe the repository, so they stay.
        assertEquals("main", scoped.branch)
    }

    @Test
    fun oneProjectsResultCannotBeUsedForAnother() {
        val first = File("/tmp/closecode-scope/app")
        val second = File("/tmp/closecode-scope/other")
        assertTrue(GitScope.matches(first, first))
        assertFalse(GitScope.matches(first, second))
        assertFalse(GitScope.matches(first, null))
        assertTrue(GitScope.matches(null, null))
    }
}
