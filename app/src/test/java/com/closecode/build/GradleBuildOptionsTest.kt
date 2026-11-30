package com.closecode.build

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GradleBuildOptionsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun defaultsMatchTheEnvironmentBuild() {
        val options = GradleBuildOptions()

        assertEquals(GradleBuildOptions.ENVIRONMENT_HEAP_MB, options.maxHeapMb)
        assertTrue(options.jvmArgs().contains("-Xmx2048m -Dfile.encoding=UTF-8"))
        assertFalse(options.jvmArgs().contains("workers"))
        assertFalse(options.jvmArgs().contains("parallel"))
        assertFalse(options.jvmArgs().contains("vfs.watch"))
        assertFalse(options.jvmArgs().contains("kotlin.daemon"))
    }

    @Test
    fun aProjectRecordCannotRestoreTheOldPerformanceOverrides() {
        File(tmp.root, ".closecode.json").writeText(
            """
            {
              "gradle": {
                "heapMb": 3072,
                "workers": 8,
                "parallel": true,
                "fileWatching": true
              }
            }
            """.trimIndent(),
        )

        val options = GradleBuildOptions.forProject(tmp.root)

        assertEquals(GradleBuildOptions.ENVIRONMENT_HEAP_MB, options.maxHeapMb)
        assertFalse(options.jvmArgs().contains("workers"))
        assertFalse(options.jvmArgs().contains("parallel"))
        assertFalse(options.jvmArgs().contains("vfs.watch"))
    }

    @Test
    fun proxySettingsStillComeFromTheProjectRecord() {
        File(tmp.root, ".closecode.json").writeText(
            """
            {
              "gradle": {
                "proxyHost": "127.0.0.1",
                "proxyPort": 8080,
                "proxyUser": "u",
                "proxyPassword": "p"
              }
            }
            """.trimIndent(),
        )

        val options = GradleBuildOptions.forProject(tmp.root)

        assertTrue(options.jvmArgs().contains("-Dhttp.proxyHost=127.0.0.1"))
        assertTrue(options.jvmArgs().contains("-Dhttps.proxyPort=8080"))
        assertTrue(options.jvmArgs().contains("-Dhttp.proxyUser=u"))
        assertTrue(options.jvmArgs().contains("-Dhttps.proxyPassword=p"))
    }

    @Test
    fun aMissingOrBrokenRecordFallsBackToTheEnvironment() {
        val options = GradleBuildOptions.forProject(tmp.root)
        assertEquals(GradleBuildOptions.ENVIRONMENT_HEAP_MB, options.maxHeapMb)

        File(tmp.root, ".closecode.json").writeText("{ not json")
        val broken = GradleBuildOptions.forProject(tmp.root)
        assertEquals(GradleBuildOptions.ENVIRONMENT_HEAP_MB, broken.maxHeapMb)
    }

    @Test
    fun linuxCpuListsAreCountedExactly() {
        assertEquals(7, GradleBuildOptions.parseCpuList("0-3,6,8-9"))
        assertEquals(1, GradleBuildOptions.parseCpuList("0"))
        assertEquals(3, GradleBuildOptions.parseCpuList(" 1 - 3 "))
        assertNull(GradleBuildOptions.parseCpuList(null))
        assertNull(GradleBuildOptions.parseCpuList(""))
        assertNull(GradleBuildOptions.parseCpuList("0-"))
        assertNull(GradleBuildOptions.parseCpuList("3-1"))
        assertNull(GradleBuildOptions.parseCpuList("cpu"))
    }

    @Test
    fun cpuInfoReportsCpuFactsWithoutClaimingWorkerOverrides() {
        val info = GradleBuildOptions.cpuInfo()

        assertTrue(info.allowed >= 1)
        assertTrue(info.online >= 1)
        assertTrue(info.total >= info.online)

        val json = info.toJson()
        assertEquals("default", json.get("workers").asString)
        assertFalse(json.get("parallel").asBoolean)
    }

    @Test
    fun cpuInfoJsonExplainsAnAndroidCpuLimit() {
        val json = CpuInfo(allowed = 2, online = 8, total = 8).toJson()

        assertEquals(2, json.get("allowed").asInt)
        assertEquals(8, json.get("online").asInt)
        assertEquals(8, json.get("total").asInt)
        assertTrue(json.get("remedy").asString.contains("2 of 8 CPUs"))
        assertTrue(json.get("remedy").asString.contains("Gradle uses its default worker count"))
    }
}
