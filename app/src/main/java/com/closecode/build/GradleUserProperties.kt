package com.closecode.build

import java.io.File

/**
 * Values Gradle must see even when the build starts from a project's own `./gradlew`.
 *
 * `closecode build` passes these on its command line, but a wrapper invocation has no such
 * flags. Gradle always reads `$GRADLE_USER_HOME/gradle.properties`, so the ARM64 aapt2 and
 * the installed JDK are written there too. The same file carries the build-speed defaults.
 * Other lines in the file belong to the user and are preserved.
 */
object GradleUserProperties {

    const val AAPT2_KEY = "android.aapt2FromMavenOverride"
    const val JAVA_HOME_KEY = "org.gradle.java.home"
    const val PARALLEL_KEY = "org.gradle.parallel"
    const val CACHING_KEY = "org.gradle.caching"
    const val KOTLIN_STRATEGY_KEY = "kotlin.compiler.execution.strategy"

    private val SPEED_DEFAULTS = linkedMapOf(
        PARALLEL_KEY to "true",
        CACHING_KEY to "true",
        KOTLIN_STRATEGY_KEY to "in-process",
    )

    fun ensure(gradleHome: File, aapt2: File?, javaHome: File?): Boolean {
        val required = buildMap {
            if (aapt2?.isFile == true) put(AAPT2_KEY, aapt2.absolutePath)
            if (javaHome != null && File(javaHome, "bin/java").isFile) {
                put(JAVA_HOME_KEY, javaHome.absolutePath)
            }
        }

        val file = File(gradleHome, "gradle.properties")
        val existing = if (file.isFile) {
            runCatching { file.readLines() }.getOrNull()
        } else {
            null
        }
        val lines = existing ?: emptyList()
        val seen = mutableSetOf<String>()
        val next = mutableListOf<String>()
        lines.forEach { line ->
            val key = line.substringBefore('=').trim()
            val replacement = required[key]
            if (replacement != null) {
                if (seen.add(key)) next += "$key=$replacement"
            } else {
                if (key.isNotEmpty() && !key.startsWith("#")) seen += key
                next += line
            }
        }
        required.forEach { (key, value) ->
            if (seen.add(key)) next += "$key=$value"
        }
        SPEED_DEFAULTS.forEach { (key, value) ->
            if (seen.add(key)) next += "$key=$value"
        }
        if (next == lines) return false
        gradleHome.mkdirs()
        file.writeText(next.joinToString("\n", postfix = "\n"))
        return true
    }
}
