package com.closecode.control

import com.closecode.build.GradleUserProperties
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeedCommandTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theEnvironmentSettingsAreAddedToAnExistingProject() {
        val project = tmp.newFolder("project")
        File(project, "gradle.properties").writeText(
            "android.enableJetifier=true\n" +
                "custom.line=kept\n",
        )

        val result = SpeedCommand.apply(project)

        val text = File(project, "gradle.properties").readText()
        assertTrue(text.contains("${GradleUserProperties.ANDROIDX_KEY}=true"))
        assertTrue(
            text.contains(
                "${GradleUserProperties.JVMARGS_KEY}=${GradleUserProperties.JVMARGS_VALUE}",
            ),
        )
        assertTrue(text.contains("custom.line=kept"))
        assertTrue(text.contains("android.enableJetifier=true"))
        assertTrue(result.jetifier)
        assertEquals(2, result.added.size)
    }

    @Test
    fun oldSpeedKeysAreRemovedAndReplacedWithTheEnvironmentSettings() {
        val project = tmp.newFolder("project-old")
        File(project, "gradle.properties").writeText(
            "org.gradle.parallel=false\n" +
                "org.gradle.caching=false\n" +
                "kotlin.compiler.execution.strategy=daemon\n" +
                "keep.me=true\n",
        )

        val result = SpeedCommand.apply(project)

        val lines = File(project, "gradle.properties").readLines()
        assertFalse(lines.any { it.startsWith("org.gradle.parallel=") })
        assertFalse(lines.any { it.startsWith("org.gradle.caching=") })
        assertFalse(lines.any { it.startsWith("kotlin.compiler.execution.strategy=") })
        assertTrue(lines.any { it == "${GradleUserProperties.ANDROIDX_KEY}=true" })
        assertTrue(
            lines.any {
                it == "${GradleUserProperties.JVMARGS_KEY}=${GradleUserProperties.JVMARGS_VALUE}"
            },
        )
        assertTrue(lines.any { it == "keep.me=true" })
        assertEquals(3, result.removed.size)
    }

    @Test
    fun aProjectThatAlreadyMatchesIsNotChanged() {
        val project = tmp.newFolder("project-fast")
        File(project, "gradle.properties").writeText(
            SpeedCommand.ENVIRONMENT_SETTINGS.joinToString("\n") { "${it.first}=${it.second}" } + "\n",
        )
        val before = File(project, "gradle.properties").readText()

        val result = SpeedCommand.apply(project)

        assertFalse(result.changed)
        assertEquals(before, File(project, "gradle.properties").readText())
    }

    @Test
    fun theDeprecatedJetifierIsOnlyDroppedWhenAsked() {
        val project = tmp.newFolder("project-jetifier")
        File(project, "gradle.properties").writeText(
            "android.enableJetifier=true\nandroid.useAndroidX=true\n",
        )

        SpeedCommand.apply(project, dropJetifier = true)

        val text = File(project, "gradle.properties").readText()
        assertFalse(text.contains("android.enableJetifier"))
        assertTrue(text.contains("android.useAndroidX=true"))
    }

    @Test
    fun aProjectWithoutAPropertiesFileGetsOne() {
        val project = tmp.newFolder("project-empty")

        val result = SpeedCommand.apply(project)

        assertTrue(result.changed)
        val text = File(project, "gradle.properties").readText()
        assertTrue(text.contains("${GradleUserProperties.ANDROIDX_KEY}=true"))
        assertTrue(
            text.contains(
                "${GradleUserProperties.JVMARGS_KEY}=${GradleUserProperties.JVMARGS_VALUE}",
            ),
        )
        assertFalse(text.contains("org.gradle.parallel="))
    }
}
