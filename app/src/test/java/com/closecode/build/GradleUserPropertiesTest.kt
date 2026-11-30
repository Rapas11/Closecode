package com.closecode.build

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GradleUserPropertiesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun writesTheEnvironmentSettingsAndThePhoneToolchain() {
        val home = tmp.newFolder("gradle-home")
        val aapt2 = File(tmp.newFolder("build-tools"), "aapt2").apply { writeText("arm64") }
        val javaHome = tmp.newFolder("jdk17")
        File(javaHome, "bin").mkdirs()
        File(javaHome, "bin/java").writeText("java")

        assertTrue(GradleUserProperties.ensure(home, aapt2, javaHome))

        val text = File(home, "gradle.properties").readText()
        assertTrue(text.contains("${GradleUserProperties.AAPT2_KEY}=${aapt2.absolutePath}"))
        assertTrue(text.contains("${GradleUserProperties.JAVA_HOME_KEY}=${javaHome.absolutePath}"))
        assertTrue(text.contains("${GradleUserProperties.ANDROIDX_KEY}=true"))
        assertTrue(text.contains("${GradleUserProperties.JVMARGS_KEY}=${GradleUserProperties.JVMARGS_VALUE}"))
        assertFalse(text.contains("org.gradle.parallel="))
        assertFalse(text.contains("org.gradle.caching="))
        assertFalse(text.contains("kotlin.compiler.execution.strategy="))
    }

    @Test
    fun replacesOldValuesRemovesSpeedKeysAndKeepsEverythingElse() {
        val home = tmp.newFolder("gradle-home")
        val aapt2 = File(tmp.newFolder("build-tools"), "aapt2").apply { writeText("arm64") }
        File(home, "gradle.properties").writeText(
            "# user settings\n" +
                "org.gradle.parallel=true\n" +
                "org.gradle.caching=true\n" +
                "kotlin.compiler.execution.strategy=in-process\n" +
                "${GradleUserProperties.AAPT2_KEY}=/old/aapt2\n" +
                "${GradleUserProperties.AAPT2_KEY}=/duplicate/aapt2\n" +
                "custom.line=kept\n",
        )

        assertTrue(GradleUserProperties.ensure(home, aapt2, null))

        val text = File(home, "gradle.properties").readText()
        assertTrue("# user settings" in text)
        assertTrue("custom.line=kept" in text)
        assertFalse("org.gradle.parallel=" in text)
        assertFalse("org.gradle.caching=" in text)
        assertFalse("kotlin.compiler.execution.strategy=" in text)
        assertTrue("${GradleUserProperties.AAPT2_KEY}=${aapt2.absolutePath}" in text)
        assertFalse("/old/aapt2" in text)
        assertFalse("/duplicate/aapt2" in text)
        assertEquals(1, text.lines().count { it.startsWith("${GradleUserProperties.AAPT2_KEY}=") })
        assertTrue(text.contains("${GradleUserProperties.JVMARGS_KEY}=${GradleUserProperties.JVMARGS_VALUE}"))
    }

    @Test
    fun environmentSettingsAreWrittenWithoutARealAapt2OrJdk() {
        val home = tmp.newFolder("gradle-home")

        assertTrue(GradleUserProperties.ensure(home, null, null))

        val text = File(home, "gradle.properties").readText()
        assertTrue("${GradleUserProperties.ANDROIDX_KEY}=true" in text)
        assertTrue("${GradleUserProperties.JVMARGS_KEY}=${GradleUserProperties.JVMARGS_VALUE}" in text)
        assertFalse(GradleUserProperties.AAPT2_KEY in text)
        assertFalse(GradleUserProperties.JAVA_HOME_KEY in text)
        assertFalse("org.gradle.parallel=" in text)
        assertFalse("org.gradle.caching=" in text)
        assertFalse("kotlin.compiler.execution.strategy=" in text)
    }

    @Test
    fun oldSpeedValuesAreRemovedEvenWhenTheyWereCustomized() {
        val home = tmp.newFolder("gradle-home")
        File(home, "gradle.properties").writeText(
            "org.gradle.parallel=false\n" +
                "org.gradle.caching=false\n" +
                "kotlin.compiler.execution.strategy=daemon\n" +
                "keep.me=true\n",
        )

        assertTrue(GradleUserProperties.ensure(home, null, null))

        val text = File(home, "gradle.properties").readText()
        assertFalse("org.gradle.parallel=" in text)
        assertFalse("org.gradle.caching=" in text)
        assertFalse("kotlin.compiler.execution.strategy=" in text)
        assertTrue("keep.me=true" in text)
    }

    @Test
    fun alreadyMatchingSettingsAreNotRewritten() {
        val home = tmp.newFolder("gradle-home")
        val file = File(home, "gradle.properties")
        file.writeText(
            "${GradleUserProperties.ANDROIDX_KEY}=true\n" +
                "${GradleUserProperties.JVMARGS_KEY}=${GradleUserProperties.JVMARGS_VALUE}\n",
        )
        val before = file.readText()

        assertFalse(GradleUserProperties.ensure(home, null, null))
        assertEquals(before, file.readText())
    }
}
