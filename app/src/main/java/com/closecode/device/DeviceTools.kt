package com.closecode.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.closecode.build.GradleReader
import com.closecode.build.InstallHelper
import com.closecode.build.LogcatReader
import com.closecode.device.control.InstallChecks
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * The device actions exposed by the local `closecode` bridge. Every action uses a public
 * Android API and every one can say no: install still shows the system's own confirmation,
 * screenshots need MediaProjection consent, and input needs the user to enable CloseCode's
 * accessibility service. Nothing here silently reaches another app.
 */
object DeviceTools {

    private const val DEFAULT_APK = "build/outputs/apk/debug/app-debug.apk"
    private const val FOREGROUND_TIMEOUT_MS = 2_000L
    private const val FOREGROUND_POLL_MS = 200L
    private const val INPUT_FOREGROUND_TIMEOUT_MS = 500L
    private const val TAP_RETRY_DELAY_MS = 150L
    private val systemForegroundPackages = setOf(
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
    )

    /**
     * Installs an APK.
     *
     * [apk] is the file the user named, already resolved against the folder they were in.
     * Without one, the APK the project built is used.
     */
    fun install(
        context: Context,
        project: File,
        apk: File?,
        waitMs: Long = 0,
        openSettings: Boolean = false,
    ): JsonObject {
        val target = if (apk == null) {
            val custom = File(project, DEFAULT_APK).takeIf { it.isFile }
            custom ?: com.closecode.build.GradlePlan.findAnyApk(project)
                ?: com.closecode.build.GradlePlan.findApk(project, "debug")
                ?: com.closecode.build.GradlePlan.findApk(project, "release")
        } else {
            apk.takeIf { it.isFile }
        } ?: return error("No APK to install. Build the project first or pass an APK path.")
        val packageName = packageNameOfApk(context, target)

        // P0-7 / P1-7: a package signed with a different key can never be updated in place.
        // Detect it before opening a session, and hand back the exact recovery commands.
        val apkCertificates = certificatesOf(context, apk = target)
        val installedCertificates = packageName
            ?.let { certificatesOf(context, packageName = it) }
            .orEmpty()
        if (packageName != null && installedCertificates.isNotEmpty() &&
            apkCertificates.isNotEmpty() &&
            !InstallChecks.certificatesMatch(installedCertificates, apkCertificates)
        ) {
            return InstallChecks.signatureMismatch(
                packageName = packageName,
                installed = installedCertificates,
                incoming = apkCertificates,
            )
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            if (openSettings) {
                openInstallSettings(context)
                // The user is now on the exact system screen. If they grant it while we wait,
                // continue the install instead of making them run the command again.
                val deadline = System.currentTimeMillis() + 60_000
                while (!context.packageManager.canRequestPackageInstalls() &&
                    System.currentTimeMillis() < deadline
                ) {
                    Thread.sleep(500)
                }
            }
            if (!context.packageManager.canRequestPackageInstalls()) {
                return InstallChecks.permissionNeeded(context.packageName, openSettings)
            }
        }
        val before = packageName?.let { packageStamp(context, it) }
        val accessibilityBefore = CloseCodeAccessibilityService.current() != null
        return runCatching {
            val session = InstallHelper.install(context, target, packageName.orEmpty())
            if (session < 0) {
                InstallChecks.permissionNeeded(context.packageName, openedSettings = false)
            } else {
                val installed = if (waitMs > 0 && packageName != null) {
                    waitForInstall(context, packageName, before, waitMs)
                } else {
                    false
                }
                ok().apply {
                    addProperty("session", session)
                    addProperty("apk", target.absolutePath)
                    addProperty("package", packageName.orEmpty())
                    if (apkCertificates.isNotEmpty()) {
                        addProperty("signature", apkCertificates.first())
                    }
                    val accessibilityAfter = CloseCodeAccessibilityService.current() != null
                    if (!accessibilityAfter) {
                        addProperty("accessibility", false)
                        if (accessibilityBefore) addProperty("accessibilityChanged", true)
                        addProperty(
                            "accessibilityNote",
                            "Installing an APK can turn off CloseCode's accessibility service. " +
                                "Run closecode accessibility status; if it is off, ask the user to enable it.",
                        )
                    }
                    if (installed) {
                        addProperty("installed", true)
                    } else if (waitMs > 0) {
                        addProperty("needsUser", true)
                        addProperty(
                            "note",
                            "Android is still showing its install confirmation. " +
                                "Ask the user to confirm, then run closecode app.",
                        )
                    } else {
                        addProperty("note", "Android is showing its install confirmation.")
                    }
                }
            }
        }.getOrElse { error(it.message ?: it.javaClass.simpleName) }
    }

    fun launch(context: Context, project: File?, packageArgument: String?): JsonObject {
        val packageName = packageArgument?.takeIf { it.isNotBlank() }
            ?: project?.let { packageNameOfProject(it) }
            ?: return error("No package name. Open a built app or pass one to launch.")
        val intent = InstallHelper.launchIntent(context, packageName)
            ?: return error("$packageName is not installed.")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            ok().apply {
                addProperty("package", packageName)
                addProperty("activity", intent.component?.flattenToShortString().orEmpty())
            }
        }.getOrElse { error("Android did not open $packageName: ${it.message ?: it.javaClass.simpleName}") }
    }

    fun packageName(project: File?, argument: String?): String? =
        argument?.takeIf { it.isNotBlank() } ?: project?.let { packageNameOfProject(it) }

    fun appStatus(context: Context, project: File?, packageArgument: String?): JsonObject {
        val packageName = packageName(project, packageArgument)
        val service = CloseCodeAccessibilityService.current()
        val snapshot = service?.snapshot()
        return ok().apply {
            addProperty("package", packageName.orEmpty())
            if (packageName != null) {
                addProperty("installed", InstallHelper.isInstalled(context, packageName))
            }
            addProperty("accessibility", service != null)
            if (snapshot != null) {
                addProperty("foreground", snapshot.packageName)
                addProperty("activity", snapshot.activity)
                addProperty("width", snapshot.width)
                addProperty("height", snapshot.height)
                addProperty("nodes", snapshot.nodes.size)
                addProperty("truncated", snapshot.truncated)
            }
        }
    }

    fun waitForForeground(
        project: File?,
        packageArgument: String?,
        timeoutMs: Long,
    ): JsonObject {
        val packageName = packageName(project, packageArgument)
            ?: return error("No package name. Open a built app or pass one to wait for.")
        val service = CloseCodeAccessibilityService.current()
            ?: return error("Enable CloseCode in Settings > Accessibility, then try again.")
                .apply { addProperty("needsAccessibility", true) }
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(1_000, 120_000)
        var foreground = service.foregroundPackage()
        while (System.currentTimeMillis() < deadline) {
            foreground = service.foregroundPackage()
            if (foreground == packageName) {
                val snapshot = service.snapshot()
                return ok().apply {
                    addProperty("package", packageName)
                    addProperty("foreground", foreground)
                    addProperty("activity", snapshot.activity)
                }
            }
            Thread.sleep(250)
        }
        return error("$packageName did not come to the foreground.")
            .apply {
                addProperty("package", packageName)
                addProperty("foreground", foreground.orEmpty())
            }
    }

    fun stop(context: Context, project: File?, packageArgument: String?): JsonObject {
        val packageName = packageName(project, packageArgument)
            ?: return error("No package name. Open a built app or pass one to stop.")
        val service = CloseCodeAccessibilityService.current()
        val home = service?.key("home") == true
        val killed = runCatching {
            context.getSystemService(ActivityManager::class.java)
                ?.killBackgroundProcesses(packageName)
            true
        }.getOrDefault(false)
        return ok().apply {
            addProperty("package", packageName)
            addProperty("home", home)
            addProperty("killed", killed)
            if (!home) {
                addProperty(
                    "note",
                    "The app was sent to the background. Enable accessibility to press Home first.",
                )
            }
        }
    }

    fun ui(
        context: Context? = null,
        arguments: List<String>,
        expectedPackage: String? = null,
    ): JsonObject {
        val service = CloseCodeAccessibilityService.current()
            ?: return error("Enable CloseCode in Settings > Accessibility, then try again.")
                .apply { addProperty("needsAccessibility", true) }
        val action = arguments.firstOrNull()?.lowercase(Locale.US) ?: "dump"
        val rest = arguments.drop(1)
        val expected = expectedPackage?.takeIf { it.isNotBlank() }
        var foreground = if (expected != null) {
            awaitForeground(
                timeoutMs = FOREGROUND_TIMEOUT_MS,
                expected = expected,
                pollMs = FOREGROUND_POLL_MS,
                foreground = { service.foregroundPackage() },
            )
        } else {
            service.foregroundPackage()
        }
        // Any UI action can open the project app when it is not already in front. Waiting,
        // dumping and scrolling used to fail with wrong_package unless the caller launched it
        // first, which made a navigation script stop halfway.
        if (expected != null && foreground != expected && context != null &&
            action != "launch" && action != "open"
        ) {
            val launched = launch(context, null, expected)
            if (launched.get("ok")?.asBoolean == true) {
                foreground = awaitForeground(
                    timeoutMs = FOREGROUND_TIMEOUT_MS,
                    expected = expected,
                    pollMs = FOREGROUND_POLL_MS,
                    foreground = { service.foregroundPackage() },
                )
            }
        }
        if (expected != null && foreground != expected &&
            action != "launch" && action != "open"
        ) {
            return error(
                "$expected is not in the foreground (currently ${foreground?.ifBlank { "unknown" } ?: "unknown"}).",
            ).apply {
                addProperty("code", "wrong_package")
                addProperty("action", action)
                addProperty("expected", expected)
                addProperty("foreground", foreground.orEmpty())
                addProperty("remedy", "Run closecode apps launch $expected, wait, then retry.")
            }
        }
        AutomationStatus.begin("ui $action")
        return try {
            when (action) {
            "launch", "open" -> {
                val pkg = rest.firstOrNull()?.takeIf { !it.startsWith("-") }
                    ?: expected
                    ?: return error("Use: ui launch PACKAGE")
                val target = context ?: return error("Launching needs an app context.")
                launch(target, null, pkg)
            }
            "back", "home", "recents", "recent", "notifications", "notification" -> {
                val key = when (action) {
                    "recents", "recent" -> "recents"
                    "notifications", "notification" -> "notifications"
                    else -> action
                }
                if (service.key(key)) {
                    ok().apply {
                        addProperty("action", key)
                        addProperty("foreground", service.foregroundPackage().orEmpty())
                    }
                } else {
                    error("Android refused the $key key.")
                }
            }
            "key" -> {
                val key = rest.firstOrNull()?.lowercase(Locale.US) ?: "back"
                if (service.key(key)) ok().apply { addProperty("action", "key"); addProperty("key", key) }
                else error("Android refused the $key key.")
            }
            "dump", "tree" -> {
                val limit = optionInt(rest, "--limit") ?: 500
                val snapshot = service.snapshot(limit)
                ok().apply {
                    addProperty("action", "dump")
                    add("snapshot", snapshotJson(snapshot))
                }
            }
            "tap" -> {
                val rawX = optionFloat(rest, "--x")
                val rawY = optionFloat(rest, "--y")
                if (rawX != null && rawY != null) {
                    val result = runBlocking {
                        tapWithRetry(
                            find = {
                                val current = service.foregroundPackage()
                                if (expected == null || current == expected) Unit else null
                            },
                            tap = { service.tap(rawX, rawY) },
                            retryDelayMs = TAP_RETRY_DELAY_MS,
                        )
                    }
                    return if (result.tapped) {
                        ok().apply {
                            addProperty("action", "tap")
                            addProperty("x", rawX)
                            addProperty("y", rawY)
                            addProperty("attempts", result.attempts)
                            addProperty("foreground", service.foregroundPackage().orEmpty())
                        }
                    } else {
                        error("Tap was refused.").apply {
                            addProperty("action", "tap")
                            addProperty("attempts", result.attempts)
                        }
                    }
                }
                val selector = UiSelector.parse(rest)
                    ?: return error("Use: ui tap --text TEXT|--id ID|--desc DESC [--index N] or --x X --y Y")
                val result = runBlocking {
                    tapWithRetry(
                        find = {
                            val current = service.foregroundPackage()
                            if (expected == null || current == expected) service.find(selector) else null
                        },
                        tap = { node -> service.tap(node) },
                        retryDelayMs = TAP_RETRY_DELAY_MS,
                    )
                }
                val node = result.value?.let { found ->
                    runCatching { service.describe(found) }.getOrNull()
                }
                if (result.tapped) {
                    ok().apply {
                        addProperty("action", "tap")
                        addProperty("attempts", result.attempts)
                        addProperty("foreground", service.foregroundPackage().orEmpty())
                        node?.let { add("node", nodeJson(it)) }
                    }
                } else {
                    error(if (node == null) "No visible node matched." else "Tap was refused.").apply {
                        addProperty("action", "tap")
                        addProperty("attempts", result.attempts)
                        addProperty("foreground", service.foregroundPackage().orEmpty())
                        node?.let { add("node", nodeJson(it)) }
                    }
                }
            }
            "wait" -> {
                var timeoutMs = 5_000L
                var gone = false
                val selectorArgs = ArrayList<String>()
                var index = 0
                while (index < rest.size) {
                    when (rest[index].lowercase(Locale.US)) {
                        "--timeout" -> {
                            timeoutMs = rest.getOrNull(index + 1)?.toLongOrNull()
                                ?: return error("Use: ui wait ... --timeout MILLISECONDS")
                            index++
                        }
                        "--gone", "--absent" -> gone = true
                        else -> selectorArgs.add(rest[index])
                    }
                    index++
                }
                val selector = UiSelector.parse(selectorArgs)
                    ?: return error("Use: ui wait --text TEXT|--id ID|--desc DESC [--gone]")
                val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(100, 60_000)
                var matched = false
                while (System.currentTimeMillis() < deadline) {
                    val present = service.snapshot().find(selector) != null
                    if (present != gone) {
                        matched = true
                        break
                    }
                    runBlocking { delay(150) }
                }
                JsonObject().apply {
                    addProperty("ok", matched)
                    addProperty("action", "wait")
                    addProperty("found", !gone && matched)
                    addProperty("gone", gone && matched)
                    addProperty("timedOut", !matched)
                    if (!matched) {
                        addProperty(
                            "error",
                            if (gone) "The node was still visible." else "The node was not found.",
                        )
                    }
                    addProperty("foreground", service.foregroundPackage().orEmpty())
                }
            }
            "assert" -> {
                val selector = UiSelector.parse(rest)
                    ?: return error("Use: ui assert --text TEXT|--id ID|--desc DESC")
                val node = service.snapshot().find(selector)
                if (node == null) {
                    error("No visible node matched.")
                        .apply {
                            addProperty("action", "assert")
                            addProperty("found", false)
                            addProperty("foreground", service.foregroundPackage().orEmpty())
                        }
                } else {
                    ok().apply {
                        addProperty("action", "assert")
                        addProperty("found", true)
                        add("node", nodeJson(node))
                    }
                }
            }
            "type", "text" -> {
                val flagIndex = rest.indexOfFirst { it.equals("--text", ignoreCase = true) }
                val value = when {
                    flagIndex >= 0 -> rest.getOrNull(flagIndex + 1).orEmpty()
                    rest.size == 1 && rest[0].startsWith("--text=") -> rest[0].removePrefix("--text=")
                    else -> rest.filterNot { it.equals("--clear", ignoreCase = true) }.joinToString(" ")
                }
                if (rest.any { it.equals("--clear", ignoreCase = true) }) service.text("")
                if (value.isEmpty()) return error("Use: ui type --text TEXT or ui type TEXT")
                if (service.text(value)) {
                    ok().apply {
                        addProperty("action", "type")
                        addProperty("characters", value.length)
                        addProperty("foreground", service.foregroundPackage().orEmpty())
                    }
                } else {
                    error("No focused text field accepted the text.")
                }
            }
            "scroll" -> {
                val first = rest.firstOrNull()?.lowercase(Locale.US)
                val direction = first?.takeIf {
                    it == "up" || it == "down" || it == "left" || it == "right" ||
                        it == "forward" || it == "back"
                } ?: "down"
                val selectorArgs = if (direction == first) rest.drop(1) else rest
                val selector = selectorArgs.takeIf { it.isNotEmpty() }?.let { UiSelector.parse(it) }
                val done = runBlocking { service.scroll(direction, selector) }
                if (done) {
                    ok().apply {
                        addProperty("action", "scroll")
                        addProperty("direction", direction)
                    }
                } else {
                    error("There is nothing to scroll.")
                }
            }
            "swipe" -> {
                val numbers = rest.mapNotNull { it.toFloatOrNull() }
                if (numbers.size < 4) {
                    return error("Use: ui swipe X1 Y1 X2 Y2 [MILLISECONDS]")
                }
                val duration = numbers.getOrNull(4)?.toLong()?.coerceIn(50, 10_000) ?: 300
                val done = runBlocking {
                    service.swipe(numbers[0], numbers[1], numbers[2], numbers[3], duration)
                }
                if (done) {
                    ok().apply {
                        addProperty("action", "swipe")
                        addProperty("duration", duration)
                    }
                } else {
                    error("Swipe was refused.")
                }
            }
            "longpress", "long-press" -> {
                val x = optionFloat(rest, "--x")
                val y = optionFloat(rest, "--y")
                val done = if (x != null && y != null) {
                    runBlocking { service.longPress(x, y) }
                } else {
                    val selector = UiSelector.parse(rest)
                        ?: return error("Use: ui longpress --text TEXT|--id ID|--desc DESC or --x X --y Y")
                    val node = service.find(selector)
                        ?: return error("No visible node matched.")
                    val described = service.describe(node)
                    runBlocking { service.longPress(described.centerX.toFloat(), described.centerY.toFloat()) }
                }
                if (done) ok().apply { addProperty("action", "longpress") }
                else error("Long press was refused.")
            }
            else -> error("Use: ui dump|tap|back|swipe|longpress|type|scroll|wait|assert|launch ...")
            }
        } finally {
            AutomationStatus.end()
        }
    }

    private fun snapshotJson(snapshot: UiSnapshot): JsonObject = JsonObject().apply {
        addProperty("package", snapshot.packageName)
        addProperty("activity", snapshot.activity)
        addProperty("width", snapshot.width)
        addProperty("height", snapshot.height)
        addProperty("truncated", snapshot.truncated)
        addProperty("shape", "flat-nodes")
        add("nodes", JsonArray().apply { snapshot.nodes.forEach { add(nodeJson(it)) } })
    }

    private fun nodeJson(node: UiNode): JsonObject = JsonObject().apply {
        addProperty("text", if (node.password) "[redacted]" else node.text)
        addProperty("description", if (node.password) "" else node.description)
        addProperty("id", node.id)
        addProperty("class", node.className)
        add("bounds", JsonArray().apply { node.bounds.forEach { add(it) } })
        addProperty("clickable", node.clickable)
        addProperty("enabled", node.enabled)
        addProperty("focused", node.focused)
        addProperty("scrollable", node.scrollable)
        addProperty("visible", node.visible)
        addProperty("password", node.password)
        addProperty("depth", node.depth)
    }

    private fun optionInt(arguments: List<String>, name: String): Int? {
        val index = arguments.indexOf(name)
        return if (index >= 0) arguments.getOrNull(index + 1)?.toIntOrNull() else null
    }

    private fun optionFloat(arguments: List<String>, name: String): Float? {
        val index = arguments.indexOf(name)
        return if (index >= 0) {
            arguments.getOrNull(index + 1)?.toFloatOrNull()?.takeIf { it.isFinite() }
        } else {
            null
        }
    }

    fun logcat(project: File?, packageArgument: String?, limit: Int): JsonObject {
        val packageName = packageArgument?.takeIf { it.isNotBlank() }
            ?: project?.let { packageNameOfProject(it) }.orEmpty()
        val snapshot = LogcatReader.read(packageName, limit.coerceIn(1, 5000))
        return ok().apply {
            addProperty("package", packageName)
            add("lines", JsonArray().apply {
                snapshot.lines.forEach { line ->
                    add(JsonObject().apply {
                        addProperty("index", line.index)
                        addProperty("level", line.level.name.lowercase(Locale.US))
                        addProperty("text", line.text)
                    })
                }
            })
            snapshot.note?.let { addProperty("note", it) }
        }
    }

    /**
     * Exports a file or a folder.
     *
     * [source] is the file the user named, already resolved against the folder they were in.
     * Without one, the whole project is exported.
     */
    fun export(context: Context, project: File, source: File?): JsonObject {
        val from = source ?: project
        if (!from.exists()) return error("There is nothing to export at ${from.path}.")
        val outputDir = File(context.filesDir, "exports")
        return runCatching {
            val target = ExportHelper.export(from, outputDir)
            ok().apply {
                addProperty("path", target.absolutePath)
                addProperty("bytes", target.length())
                addProperty("kind", if (from.isDirectory) "project" else "file")
            }
        }.getOrElse { error("Export failed: ${it.message ?: it.javaClass.simpleName}") }
    }

    fun screenshot(
        context: Context,
        project: File,
        argument: String?,
        expectedPackage: String? = null,
    ): JsonObject {
        val expected = expectedPackage?.takeIf { it.isNotBlank() }
        if (expected != null) {
            val service = CloseCodeAccessibilityService.current()
                ?: return error("Accessibility is needed to verify the selected app before a screenshot.")
                    .apply { addProperty("needsAccessibility", true) }
            var foreground = service.foregroundPackage()
            if (foreground != expected && foreground !in systemForegroundPackages) {
                val launched = launch(context, null, expected)
                if (launched.get("ok")?.asBoolean == true) {
                    foreground = awaitForeground(
                        timeoutMs = 15_000,
                        expected = expected,
                        pollMs = 250,
                        foreground = { service.foregroundPackage() },
                    )
                }
            }
            if (foreground != expected && foreground !in systemForegroundPackages) {
                return error(
                    "$expected is not in the foreground (currently ${foreground?.ifBlank { "unknown" } ?: "unknown"}).",
                ).apply {
                    addProperty("code", "wrong_package")
                    addProperty("expected", expected)
                    addProperty("foreground", foreground.orEmpty())
                    addProperty("remedy", "CloseCode opened the selected app but it did not come to the front. Try again.")
                }
            }
        }
        // Captures are private and short-lived. The project argument is kept for the bridge's
        // signature, but the image never goes into the project or its Git history.
        val output = ScreenshotStore.newFile(context)
        val result = runBlocking { ScreenshotController.capture(context, output) }
        return if (result.ok) {
            ok().apply {
                addProperty("path", output.absolutePath)
                addProperty("bytes", output.length())
                addProperty("expiresInSeconds", ScreenshotStore.MAX_AGE_MS / 1_000)
                addProperty("note", "The screenshot is private and is deleted after 10 minutes.")
            }
        } else {
            error(result.message)
        }
    }

    fun input(
        arguments: List<String>,
        expectedPackage: String? = null,
        context: Context? = null,
    ): JsonObject {
        val action = arguments.firstOrNull()?.lowercase(Locale.US)
            ?: return error("Use: input tap|swipe|text|key ...")
        val service = CloseCodeAccessibilityService.current()
            ?: return error("Enable CloseCode in Settings > Accessibility, then try again.")
                .apply { addProperty("needsAccessibility", true) }
        val expected = expectedPackage?.takeIf { it.isNotBlank() }
        if (expected != null && action in setOf("tap", "swipe", "longpress", "long-press", "text")) {
            var foreground = service.foregroundPackage()
            if (foreground != expected && foreground !in systemForegroundPackages && context != null) {
                val launched = launch(context, null, expected)
                if (launched.get("ok")?.asBoolean == true) {
                    foreground = awaitForeground(
                        timeoutMs = 15_000,
                        expected = expected,
                        pollMs = 250,
                        foreground = { service.foregroundPackage() },
                    )
                }
            }
            if (foreground != expected && foreground !in systemForegroundPackages) {
                return error(
                    "$expected is not in the foreground (currently ${foreground?.ifBlank { "unknown" } ?: "unknown"}).",
                ).apply {
                    addProperty("code", "wrong_package")
                    addProperty("expected", expected)
                    addProperty("foreground", foreground.orEmpty())
                    addProperty("remedy", "CloseCode opened the selected app but it did not come to the front. Try again.")
                }
            }
        }
        AutomationStatus.begin("input $action")
        return try {
            when (action) {
            "tap" -> {
                val x = arguments.getOrNull(1)?.toFloatOrNull()
                val y = arguments.getOrNull(2)?.toFloatOrNull()
                if (x == null || y == null || !x.isFinite() || !y.isFinite()) {
                    return error("Use: input tap X Y")
                }
                awaitForeground(
                    timeoutMs = INPUT_FOREGROUND_TIMEOUT_MS,
                    pollMs = FOREGROUND_POLL_MS,
                    foreground = { service.foregroundPackage() },
                )
                val result = runBlocking {
                    tapWithRetry(
                        find = {
                            val current = service.foregroundPackage()
                            if (expected == null || current == expected || current in systemForegroundPackages) Unit else null
                        },
                        tap = { service.tap(x, y) },
                        retryDelayMs = TAP_RETRY_DELAY_MS,
                    )
                }
                if (result.tapped) {
                    ok().apply {
                        addProperty("action", action)
                        addProperty("attempts", result.attempts)
                        addProperty("foreground", service.foregroundPackage().orEmpty())
                    }
                } else {
                    error("Tap was refused.").apply {
                        addProperty("action", action)
                        addProperty("attempts", result.attempts)
                        addProperty("foreground", service.foregroundPackage().orEmpty())
                    }
                }
            }
            "swipe" -> {
                val x1 = arguments.getOrNull(1)?.toFloatOrNull()
                val y1 = arguments.getOrNull(2)?.toFloatOrNull()
                val x2 = arguments.getOrNull(3)?.toFloatOrNull()
                val y2 = arguments.getOrNull(4)?.toFloatOrNull()
                if (x1 == null || y1 == null || x2 == null || y2 == null ||
                    !x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()
                ) {
                    return error("Use: input swipe X1 Y1 X2 Y2 [milliseconds]")
                }
                val duration = arguments.getOrNull(5)?.toLongOrNull()?.coerceIn(50, 10_000) ?: 300
                val done = runBlocking { service.swipe(x1, y1, x2, y2, duration) }
                if (done) ok().apply { addProperty("action", action) } else error("Swipe was refused.")
            }
            "longpress", "long-press" -> {
                val x = arguments.getOrNull(1)?.toFloatOrNull()
                val y = arguments.getOrNull(2)?.toFloatOrNull()
                if (x == null || y == null || !x.isFinite() || !y.isFinite()) {
                    return error("Use: input longpress X Y")
                }
                val done = runBlocking { service.longPress(x, y) }
                if (done) ok().apply { addProperty("action", "longpress") }
                else error("Long press was refused.")
            }
            "text" -> {
                val text = arguments.drop(1).joinToString(" ")
                if (text.isEmpty()) return error("Use: input text TEXT")
                if (service.text(text)) ok().apply { addProperty("action", action) }
                else error("No focused text field accepted the text.")
            }
            "key" -> {
                val key = arguments.getOrNull(1)?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
                    ?: "back"
                if (service.key(key)) ok().apply { addProperty("action", action); addProperty("key", key) }
                else error("Android refused the $key key.")
            }
            else -> error("Use: input tap|swipe|longpress|text|key ...")
            }
        } finally {
            AutomationStatus.end()
        }
    }
    private fun packageStamp(context: Context, packageName: String): Long? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
        }.lastUpdateTime
    }.getOrNull()

    private fun waitForInstall(
        context: Context,
        packageName: String,
        before: Long?,
        timeoutMs: Long,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(1_000, 120_000)
        while (System.currentTimeMillis() < deadline) {
            val after = packageStamp(context, packageName)
            if (after != null && (before == null || after > before)) return true
            Thread.sleep(400)
        }
        return false
    }

    /**
     * SHA-256 of every signing certificate, for either an installed package or an APK on disk.
     * The same digest both engines' post-signing produces, so the comparison is exact.
     */
    private fun certificatesOf(
        context: Context,
        packageName: String? = null,
        apk: File? = null,
    ): List<String> = runCatching {
        val flag = PackageManager.GET_SIGNING_CERTIFICATES
        val info = when {
            apk != null -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    apk.absolutePath,
                    PackageManager.PackageInfoFlags.of(flag.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(apk.absolutePath, flag)
            }
            packageName != null -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(flag.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, flag)
            }
            else -> null
        } ?: return@runCatching emptyList()
        val signing = info.signingInfo ?: return@runCatching emptyList()
        val signers = if (signing.hasMultipleSigners()) {
            signing.apkContentsSigners
        } else {
            signing.signingCertificateHistory
        }
        signers.orEmpty().mapNotNull { certificate ->
            runCatching {
                MessageDigest.getInstance("SHA-256")
                    .digest(certificate.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    /** Opens the exact "install unknown apps" screen for CloseCode, with a details fallback. */
    private fun openInstallSettings(context: Context): Boolean {
        val uri = Uri.parse("package:${context.packageName}")
        val direct = runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
        if (direct) return true
        return runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
    }

    private fun packageNameOfProject(project: File): String? {
        val fromBuild = runCatching {
            val json = com.google.gson.JsonParser.parseString(
                File(project, "build/build.json").readText(),
            ).asJsonObject
            json.get("packageName")?.asString
        }.getOrNull()?.takeIf { it.isNotBlank() }
        return fromBuild ?: GradleReader.read(project).packageName?.takeIf { it.isNotBlank() }
    }

    private fun packageNameOfApk(context: Context, apk: File): String? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apk.absolutePath,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
        }
        info?.packageName
    }.getOrNull()

    private fun resolve(project: File, raw: String): File? {
        val candidate = if (File(raw).isAbsolute) File(raw) else File(project, raw)
        val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        val root = runCatching { project.canonicalFile }.getOrNull() ?: return null
        return candidate.takeIf {
            canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)
        }
    }

    private fun ok(): JsonObject = JsonObject().apply { addProperty("ok", true) }

    private fun error(message: String): JsonObject = JsonObject().apply {
        addProperty("ok", false)
        addProperty("error", message)
    }
}
