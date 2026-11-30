package com.closecode.build

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * Gradle settings for one build, matched to the environment that builds CloseCode itself:
 * Gradle 8.13, `-Xmx2048m -Dfile.encoding=UTF-8`, and no worker, parallel, caching, Kotlin
 * strategy or file-watching overrides. A project record can still supply proxy settings in
 * `.closecode.json`; its old performance keys are deliberately ignored.
 */
data class GradleBuildOptions(
    val maxHeapMb: Int = ENVIRONMENT_HEAP_MB,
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

    companion object {
        /** The heap this repository's own `gradle.properties` uses. */
        const val ENVIRONMENT_HEAP_MB = 2048

        fun forProject(projectDir: File): GradleBuildOptions {
            val base = GradleBuildOptions()
            val record = runCatching {
                val file = File(projectDir, ".closecode.json")
                if (!file.isFile) null else JsonParser.parseString(file.readText()).asJsonObject
            }.getOrNull() ?: return base
            val gradle = record.getAsJsonObject("gradle") ?: record
            return base.copy(
                proxyHost = gradle.string("proxyHost"),
                proxyPort = gradle.int("proxyPort"),
                proxyUser = gradle.string("proxyUser"),
                proxyPassword = gradle.string("proxyPassword"),
            )
        }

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
            return CpuInfo(allowed, online, total)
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

        private fun JsonObject.int(name: String): Int? = runCatching {
            get(name)?.asInt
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
    }
}

/** The CPU facts a phone build reports; Gradle itself decides the worker count. */
data class CpuInfo(
    val allowed: Int,
    val online: Int,
    val total: Int,
) {
    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("allowed", allowed)
        addProperty("online", online)
        addProperty("total", total)
        addProperty("workers", "default")
        addProperty("parallel", false)
        if (allowed < total) {
            addProperty(
                "remedy",
                "Android allows CloseCode to use $allowed of $total CPUs. The app cannot " +
                    "widen that limit; Gradle uses its default worker count.",
            )
        }
    }
}
