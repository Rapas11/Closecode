package com.closecode.build

import java.io.File

/**
 * Values Gradle must see even when the build starts from a project's own `./gradlew`.
 *
 * `closecode build` passes these on its command line, but a wrapper invocation has no such
 * flags. Gradle always reads `$GRADLE_USER_HOME/gradle.properties`, so the ARM64 aapt2 and
 * the installed JDK are written there too, along with the same heap and AndroidX settings
 * this repository uses. Old phone speed overrides are removed. Other lines in the file
 * belong to the user and are preserved.
 */
object GradleUserProperties {

    const val AAPT2_KEY = "android.aapt2FromMavenOverride"
    const val JAVA_HOME_KEY = "org.gradle.java.home"
    const val JVMARGS_KEY = "org.gradle.jvmargs"
    const val JVMARGS_VALUE = "-Xmx2048m -Dfile.encoding=UTF-8"
    const val ANDROIDX_KEY = "android.useAndroidX"

    /** Settings Build 99 wrote to use every core; they no longer belong in a build. */
    val LEGACY_SPEED_KEYS = setOf(
        "org.gradle.parallel",
        "org.gradle.caching",
        "kotlin.compiler.execution.strategy",
    )

    fun ensure(gradleHome: File, aapt2: File?, javaHome: File?): Boolean {
        val required = linkedMapOf(
            ANDROIDX_KEY to "true",
            JVMARGS_KEY to JVMARGS_VALUE,
        )
        if (aapt2?.isFile == true) required[AAPT2_KEY] = aapt2.absolutePath
        if (javaHome != null && File(javaHome, "bin/java").isFile) {
            required[JAVA_HOME_KEY] = javaHome.absolutePath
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
            when {
                key in LEGACY_SPEED_KEYS -> Unit
                required.containsKey(key) -> {
                    if (seen.add(key)) next += "$key=${required[key]}"
                }
                else -> {
                    if (key.isNotEmpty() && !key.startsWith("#")) seen += key
                    next += line
                }
            }
        }
        required.forEach { (key, value) ->
            if (seen.add(key)) next += "$key=$value"
        }
        if (next == lines) return false
        gradleHome.mkdirs()
        file.writeText(next.joinToString("\n", postfix = "\n"))
        return true
    }
}
