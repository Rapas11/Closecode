package com.closecode.ui.model

import androidx.compose.runtime.Immutable
import com.closecode.build.ProjectPins

private const val FieldSep = "\u0001"

@Immutable
data class ProjectConfig(
    val packageName: String = "com.closecode.myproject",
    val language: String = "Kotlin",
    val gradleVersion: String = "8.13",
    val minSdk: String = "29",
    val compileSdk: String = "35",
    val targetSdk: String = "35",
    val buildType: String = "Debug",
) {
    fun encode(): String = listOf(
        packageName,
        language,
        gradleVersion,
        minSdk,
        compileSdk,
        targetSdk,
        buildType,
    ).joinToString(FieldSep)

    companion object {
        fun decode(raw: String): ProjectConfig = runCatching {
            val parts = raw.split(FieldSep)
            ProjectConfig(
                packageName = parts[0],
                language = parts[1],
                gradleVersion = parts[2],
                minSdk = parts[3],
                compileSdk = parts[4],
                targetSdk = parts[5],
                buildType = parts[6],
            )
        }.getOrDefault(ProjectConfig())
    }
}

val LanguageOptions = listOf("Kotlin", "Java")

val GradleOptions = listOf("8.13", "8.12", "8.9", "8.5")

val MinSdkOptions = listOf("21", "23", "24", "26", "29", "31", "33", "34", "35")

val SdkOptions = listOf("33", "34", "35", "36")

val BuildTypeOptions = listOf("Debug", "Release")

/**
 * The Gradle version is export metadata, not the on-device compiler, but a desktop build
 * still needs the selected AGP to understand the selected compileSdk. Null when compatible.
 */
fun gradleCompatibilityProblem(config: ProjectConfig): String? {
    val maxApi = ProjectPins.maxApiForGradle(config.gradleVersion)
    val compileApi = config.compileSdk.toIntOrNull() ?: return null
    if (compileApi <= maxApi) return null
    return "Gradle ${config.gradleVersion} maps to Android Gradle Plugin " +
        "${ProjectPins.agpForGradle(config.gradleVersion)}, which supports compileSdk $maxApi. " +
        "Choose a newer Gradle version for SDK $compileApi."
}

/**
 * The package name the app suggests for a new project.
 *
 * The name is broken into words first, so "My First App" becomes "myfirstapp" and not
 * "myfirstapp" with a dash in it. A word that says the same thing twice is said once, the
 * brand is left out because it is already the second part of the name, and a word that
 * starts with a digit is given a letter in front, because a package part may not start
 * with one. The result is a name that reads like the project instead of repeating it.
 */
fun defaultPackageName(projectName: String): String {
    val words = projectName
        .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
        .split(Regex("[^A-Za-z0-9]+"))
        .map { it.lowercase() }
        .filter { it.isNotBlank() }
        .filter { it != "closecode" }
        .distinct()
    val parts = mutableListOf<String>()
    words.forEach { word ->
        if (word.first().isDigit()) {
            // A number belongs to the word in front of it ("notes-2" is "notes2"), and a
            // number with no word in front of it needs a letter ("2024" is "app2024"),
            // because a package part may not start with a digit.
            if (word.all { it.isDigit() } && parts.isNotEmpty()) {
                parts[parts.lastIndex] = parts.last() + word
            } else {
                parts.add("app$word")
            }
        } else {
            parts.add(word)
        }
    }
    val tail = parts.ifEmpty { listOf("myproject") }.joinToString("")
    return "com.closecode.$tail"
}