package com.closecode.build

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * Memory and parallelism for one Gradle run, sized to the phone rather than a PC.
 * Workers default to every CPU Android allows this app to use, capped at 8; parallel
 * builds are on whenever there is more than one worker. A project can override any field
 * in `.closecode.json`:
 *
 *     { "gradle": { "heapMb": 2048, "workers": 2, "parallel": false,
 *                   "fileWatching": false,
 *                   "proxyHost": "127.0.0.1", "proxyPort": 8080 } }
 */
data class GradleBuildOptions(
    val maxHeapMb: Int = 1536,
    val workers: Int = defaultWorkers(),
    val parallel: Boolean = workers > 1,
    val fileWatching: Boolean = false,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val proxyUser: String? = null,
    val proxyPassword: String? = null,
) {
    fun jvmArgs(): String = buildString {
        append("-Xmx${maxHeapMb}m")
        append(" -Dfile.encoding=UTF-8")
        proxyHost?.takeIf { it.isNotBlank() }?.let { host ->
            append(" -Dhttp.proxyHost=$host -Dhttps.proxyHost=$host")
            proxyPort?.let { append(" -Dhttp.proxyPort=$it -Dhttps.proxyPort=$it") }
            proxyUser?.takeIf { it.isNotBlank() }?.let { user ->
                append(" -Dhttp.proxyUser=$user -Dhttps.proxyUser=$user")
                proxyPassword?.let { append(" -Dhttp.proxyPassword=$it -Dhttps.proxyPassword=$it") }
            }
        }
    }

    fun gradleProperties(): List<String> = listOf(
        "-Dorg.gradle.workers.max=$workers",
        "-Dorg.gradle.parallel=$parallel",
        "-Dorg.gradle.vfs.watch=$fileWatching",
        "-Dkotlin.daemon.jvmargs=-Xmx${maxHeapMb.coerceIn(1024, 3072)}m",
    )

    companion object {
        /** More workers than this stop helping on a phone and start costing memory. */
        const val MAX_WORKERS = 8

        fun forProject(projectDir: File): GradleBuildOptions {
            val base = GradleBuildOptions(maxHeapMb = heapFor(deviceMemoryBytes()))
            val record = runCatching {
                val file = File(projectDir, ".closecode.json")
                if (!file.isFile) null else JsonParser.parseString(file.readText()).asJsonObject
            }.getOrNull() ?: return base
            val gradle = record.getAsJsonObject("gradle") ?: record
            val workers = gradle.int("workers")?.coerceIn(1, MAX_WORKERS) ?: base.workers
            return base.copy(
                maxHeapMb = gradle.int("heapMb")?.coerceIn(512, 3072) ?: base.maxHeapMb,
                workers = workers,
                parallel = gradle.bool("parallel") ?: (workers > 1),
                fileWatching = gradle.bool("fileWatching") ?: base.fileWatching,
                proxyHost = gradle.string("proxyHost"),
                proxyPort = gradle.int("proxyPort"),
                proxyUser = gradle.string("proxyUser"),
                proxyPassword = gradle.string("proxyPassword"),
            )
        }

        /** Every CPU Android lets this process run on, capped for build workers. */
        fun defaultWorkers(): Int = allowedCpuCount().coerceIn(1, MAX_WORKERS)

        fun allowedCpuCount(): Int =
            parseCpuList(procStatusValue("Cpus_allowed_list"))
                ?: Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        fun onlineCpuCount(): Int =
            parseCpuList(readText("/sys/devices/system/cpu/online"))
                ?: Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        fun totalCpuCount(): Int =
            parseCpuList(readText("/sys/devices/system/cpu/present"))
                ?: parseCpuList(readText("/sys/devices/system/cpu/possible"))
                ?: onlineCpuCount()

        fun cpuInfo(): CpuInfo {
            val allowed = allowedCpuCount()
            val online = onlineCpuCount()
            val total = totalCpuCount().coerceAtLeast(online)
            val workers = allowed.coerceIn(1, MAX_WORKERS)
            return CpuInfo(allowed, online, total, workers, workers > 1)
        }

        /** Parses Linux CPU lists such as `0-3,6,8-9`; null means the text was unusable. */
        internal fun parseCpuList(raw: String?): Int? {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return null
            var count = 0
            for (part in text.split(',')) {
                val piece = part.trim()
                if (piece.isEmpty()) return null
                val dash = piece.indexOf('-')
                if (dash < 0) {
                    val cpu = piece.toIntOrNull() ?: return null
                    if (cpu < 0) return null
                    count++
                } else {
                    val start = piece.substring(0, dash).trim().toIntOrNull() ?: return null
                    val end = piece.substring(dash + 1).trim().toIntOrNull() ?: return null
                    if (start < 0 || end < start) return null
                    count += end - start + 1
                }
            }
            return count.takeIf { it > 0 }
        }

        fun heapFor(totalBytes: Long?): Int = when {
            totalBytes == null || totalBytes <= 0L -> 1536
            totalBytes <= 3L * GIB -> 1024
            totalBytes <= 4L * GIB -> 1536
            totalBytes <= 6L * GIB -> 2048
            totalBytes <= 8L * GIB -> 2560
            else -> 3072
        }

        fun deviceMemoryBytes(): Long? = runCatching {
            File("/proc/meminfo").useLines { lines ->
                val line = lines.firstOrNull { it.startsWith("MemTotal:") } ?: return@useLines null
                val kb = line.filter { it.isDigit() }.toLongOrNull() ?: return@useLines null
                kb * 1024L
            }
        }.getOrNull()

        private fun JsonObject.int(name: String): Int? = runCatching {
            get(name)?.asInt
        }.getOrNull()

        private fun JsonObject.bool(name: String): Boolean? = runCatching {
            get(name)?.asBoolean
        }.getOrNull()

        private fun JsonObject.string(name: String): String? = runCatching {
            get(name)?.takeUnless { it.isJsonNull }?.asString
        }.getOrNull()

        private fun procStatusValue(name: String): String? = runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("$name:") }
                    ?.substringAfter(':')
                    ?.trim()
            }
        }.getOrNull()

        private fun readText(path: String): String? = runCatching {
            File(path).readText().trim()
        }.getOrNull()

        private const val GIB = 1024L * 1024L * 1024L
    }
}

/** The CPU facts a phone build should report instead of guessing from RAM alone. */
data class CpuInfo(
    val allowed: Int,
    val online: Int,
    val total: Int,
    val workers: Int,
    val parallel: Boolean,
) {
    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("allowed", allowed)
        addProperty("online", online)
        addProperty("total", total)
        addProperty("workers", workers)
        addProperty("parallel", parallel)
        if (allowed < total) {
            addProperty(
                "remedy",
                "Android allows CloseCode to use $allowed of $total CPUs. The app cannot " +
                    "widen that limit; builds use all $allowed allowed CPUs.",
            )
        }
    }
}
