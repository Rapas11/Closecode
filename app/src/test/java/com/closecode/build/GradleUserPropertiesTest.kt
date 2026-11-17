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
    fun writesTheArmAapt2AndJdkForWrapperBuilds() {
        val home = tmp.newFolder("gradle-home")
        val aapt2 = File(tmp.newFolder("build-tools"), "aapt2").apply { writeText("arm64") }
        val javaHome = tmp.newFolder("jdk17")
        File(javaHome, "bin").mkdirs()
        File(javaHome, "bin/java").writeText("java")

        assertTrue(GradleUserProperties.ensure(home, aapt2, javaHome))

        val text = File(home, "gradle.properties").readText()
        assertTrue(text.contains("${GradleUserProperties.AAPT2_KEY}=${aapt2.absolutePath}"))
        assertTrue(text.contains("${GradleUserProperties.JAVA_HOME_KEY}=${javaHome.absolutePath}"))
        assertTrue(text.contains("${GradleUserProperties.PARALLEL_KEY}=true"))
        assertTrue(text.contains("${GradleUserProperties.CACHING_KEY}=true"))
        assertTrue(text.contains("${GradleUserProperties.KOTLIN_STRATEGY_KEY}=in-process"))
    }

    @Test
    fun replacesOldValuesAndKeepsEverythingElse() {
        val home = tmp.newFolder("gradle-home")
        val aapt2 = File(tmp.newFolder("build-tools"), "aapt2").apply { writeText("arm64") }
        File(home, "gradle.properties").writeText(
            "# user settings\n" +
                "org.gradle.parallel=true\n" +
                "${GradleUserProperties.AAPT2_KEY}=/old/aapt2\n" +
                "${GradleUserProperties.AAPT2_KEY}=/duplicate/aapt2\n",
        )

        assertTrue(GradleUserProperties.ensure(home, aapt2, null))

        val text = File(home, "gradle.properties").readText()
        assertTrue("# user settings" in text)
        assertTrue("org.gradle.parallel=true" in text)
        assertTrue("${GradleUserProperties.AAPT2_KEY}=${aapt2.absolutePath}" in text)
        assertFalse("/old/aapt2" in text)
        assertFalse("/duplicate/aapt2" in text)
        assertEquals(1, text.lines().count { it.startsWith("${GradleUserProperties.AAPT2_KEY}=") })
        assertEquals(1, text.lines().count { it.startsWith("${GradleUserProperties.PARALLEL_KEY}=") })
        assertTrue("${GradleUserProperties.CACHING_KEY}=true" in text)
        assertTrue("${GradleUserProperties.KOTLIN_STRATEGY_KEY}=in-process" in text)
    }

    @Test
    fun speedDefaultsAreWrittenWithoutARealAapt2OrJdk() {
        val home = tmp.newFolder("gradle-home")

        assertTrue(GradleUserProperties.ensure(home, null, null))

        val text = File(home, "gradle.properties").readText()
        assertTrue("${GradleUserProperties.PARALLEL_KEY}=true" in text)
        assertTrue("${GradleUserProperties.CACHING_KEY}=true" in text)
        assertTrue("${GradleUserProperties.KOTLIN_STRATEGY_KEY}=in-process" in text)
        assertFalse(GradleUserProperties.AAPT2_KEY in text)
        assertFalse(GradleUserProperties.JAVA_HOME_KEY in text)
    }

    @Test
    fun customSpeedValuesArePreserved() {
        val home = tmp.newFolder("gradle-home")
        File(home, "gradle.properties").writeText(
            "${GradleUserProperties.PARALLEL_KEY}=false\n" +
                "${GradleUserProperties.CACHING_KEY}=false\n" +
                "${GradleUserProperties.KOTLIN_STRATEGY_KEY}=daemon\n",
        )

        assertFalse(GradleUserProperties.ensure(home, null, null))
        val text = File(home, "gradle.properties").readText()
        assertTrue("${GradleUserProperties.PARALLEL_KEY}=false" in text)
        assertTrue("${GradleUserProperties.CACHING_KEY}=false" in text)
        assertTrue("${GradleUserProperties.KOTLIN_STRATEGY_KEY}=daemon" in text)
    }
}
