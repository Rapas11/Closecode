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
    fun heapFollowsDeviceRamWithinTheSpecRange() {
        assertEquals(1024, GradleBuildOptions.heapFor(2L * GIB))
        assertEquals(1536, GradleBuildOptions.heapFor(4L * GIB))
        assertEquals(2048, GradleBuildOptions.heapFor(6L * GIB))
        assertEquals(2560, GradleBuildOptions.heapFor(8L * GIB))
        assertEquals(3072, GradleBuildOptions.heapFor(12L * GIB))
    }

    @Test
    fun defaultsUseEveryAllowedCpuUpToEightAndParallelWhenThereIsMoreThanOne() {
        val options = GradleBuildOptions(maxHeapMb = 2048)
        val expected = GradleBuildOptions.allowedCpuCount()
            .coerceIn(1, GradleBuildOptions.MAX_WORKERS)
        assertEquals(expected, options.workers)
        assertEquals(expected > 1, options.parallel)
        assertTrue(options.jvmArgs().contains("-Xmx2048m"))
        assertTrue(options.gradleProperties().contains("-Dorg.gradle.workers.max=$expected"))
        assertTrue(options.gradleProperties().contains("-Dorg.gradle.parallel=${expected > 1}"))
        assertTrue(options.gradleProperties().contains("-Dorg.gradle.vfs.watch=false"))
        assertTrue(options.gradleProperties().contains("-Dkotlin.daemon.jvmargs=-Xmx2048m"))
    }

    @Test
    fun aProjectWorkerOverrideIsCappedAtEightAndTurnsParallelOn() {
        File(tmp.root, ".closecode.json").writeText("""{"gradle":{"workers":99}}""")

        val options = GradleBuildOptions.forProject(tmp.root)

        assertEquals(GradleBuildOptions.MAX_WORKERS, options.workers)
        assertTrue(options.parallel)
    }

    @Test
    fun oneWorkerMeansNoParallelUnlessTheProjectAsksForIt() {
        File(tmp.root, ".closecode.json").writeText("""{"gradle":{"workers":1}}""")

        val options = GradleBuildOptions.forProject(tmp.root)

        assertEquals(1, options.workers)
        assertFalse(options.parallel)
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
    fun cpuInfoReportsAllowedCpusAndTheWorkerCap() {
        val info = GradleBuildOptions.cpuInfo()

        assertTrue(info.allowed >= 1)
        assertTrue(info.online >= 1)
        assertTrue(info.total >= info.online)
        assertEquals(
            info.allowed.coerceIn(1, GradleBuildOptions.MAX_WORKERS),
            info.workers,
        )
        assertEquals(info.workers > 1, info.parallel)
    }

    @Test
    fun cpuInfoJsonExplainsAnAndroidCpuLimit() {
        val json = CpuInfo(allowed = 2, online = 8, total = 8, workers = 2, parallel = true)
            .toJson()

        assertEquals(2, json.get("allowed").asInt)
        assertEquals(8, json.get("online").asInt)
        assertEquals(8, json.get("total").asInt)
        assertEquals(2, json.get("workers").asInt)
        assertTrue(json.get("parallel").asBoolean)
        assertTrue(json.get("remedy").asString.contains("2 of 8 CPUs"))
    }

    @Test
    fun theProjectRecordOverridesTheDefaultsAndProxy() {
        File(tmp.root, ".closecode.json").writeText(
            """
            {
              "gradle": {
                "heapMb": 3072,
                "workers": 1,
                "parallel": true,
                "fileWatching": true,
                "proxyHost": "127.0.0.1",
                "proxyPort": 8080,
                "proxyUser": "u",
                "proxyPassword": "p"
              }
            }
            """.trimIndent(),
        )
        val options = GradleBuildOptions.forProject(tmp.root)
        assertEquals(3072, options.maxHeapMb)
        assertEquals(1, options.workers)
        assertTrue(options.parallel)
        assertTrue(options.fileWatching)
        assertTrue(options.jvmArgs().contains("-Dhttp.proxyHost=127.0.0.1"))
        assertTrue(options.jvmArgs().contains("-Dhttps.proxyPort=8080"))
    }

    @Test
    fun aMissingOrBrokenRecordFallsBackToTheDeviceDefault() {
        val options = GradleBuildOptions.forProject(tmp.root)
        assertEquals(options.workers > 1, options.parallel)
        assertTrue(options.maxHeapMb >= 1024)
        File(tmp.root, ".closecode.json").writeText("{ not json")
        val broken = GradleBuildOptions.forProject(tmp.root)
        assertEquals(broken.workers > 1, broken.parallel)
    }

    private companion object {
        const val GIB = 1024L * 1024L * 1024L
    }
}
