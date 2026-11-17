package com.closecode.ui.git

import java.io.File

/**
 * Keeps one project's file changes inside that project.
 *
 * The IDE shows the changes of the project that is open, and nothing else. Two things can
 * break that: a path that points outside the repository (a symbolic link that leaves it, a
 * path that was read from another project's answer), and state that was written before the
 * project was switched. The first is caught here, by dropping every path that is not under
 * the repository's own root; the second is caught by the callers, which key their state on
 * the project and check the root again before they write.
 */
internal object GitScope {

    /** True when [path] stays inside [root]. Absolute paths outside the root are refused. */
    fun isInside(root: File, path: String): Boolean {
        val base = root.canonicalFile
        // An empty path is the repository itself.
        if (path.isBlank()) return true
        // An absolute path is taken as it is: a path from another project must not be
        // read as a path inside this one.
        val target = if (path.startsWith("/")) File(path) else File(base, path)
        val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return false
        if (canonical == base) return true
        val rootPath = base.path
        val filePath = canonical.path
        return filePath.startsWith(rootPath + File.separator)
    }

    /** The paths of [paths] that stay inside [root]. */
    fun inside(root: File, paths: List<String>): List<String> =
        paths.filter { isInside(root, it) }

    /**
     * The snapshot of one project with every change that points outside the repository
     * removed. The branch and the counters stay as they are: they describe the repository
     * itself, not the files.
     */
    fun scoped(root: File, snapshot: GitSnapshot): GitSnapshot {
        val base = root.canonicalFile
        return snapshot.copy(
            staged = snapshot.staged.filter { isInside(base, it.path) },
            unstaged = snapshot.unstaged.filter { isInside(base, it.path) },
            untracked = snapshot.untracked.filter { isInside(base, it.path) },
            conflicts = inside(base, snapshot.conflicts),
        )
    }

    /**
     * True when a result that was produced for [requested] may still be used while the open
     * project is [current]. A late answer from the project that was closed must never land
     * in the new one.
     */
    fun matches(requested: File?, current: File?): Boolean {
        if (requested == null || current == null) return requested == current
        return runCatching { requested.canonicalFile == current.canonicalFile }.getOrDefault(false)
    }
}
