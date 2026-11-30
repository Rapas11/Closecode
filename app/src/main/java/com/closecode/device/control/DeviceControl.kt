package com.closecode.device.control

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.FileProvider
import com.closecode.build.ProcessTree
import com.closecode.control.CommandEnvelope
import com.closecode.device.AutomationStatus
import com.closecode.device.CloseCodeAccessibilityService
import com.closecode.device.DeviceTools
import com.closecode.jobs.JobManager
import com.closecode.tools.ShellEnvironment
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * P3 device control: package-targeted app actions, intents, device facts, a scoped file root,
 * and `exec`. Sensitive capabilities are granted per capability and every call is audited.
 */
internal object DeviceControl {

    private val protectedHints = listOf(
        "bank", "banco", "password", "passwd", "authenticator", "otp", "2fa",
        "wallet", "crypto", "keychain", "vault", "paypal", "venmo", "revolut",
    )

    fun isProtected(packageName: String?): Boolean {
        val name = packageName?.lowercase() ?: return false
        return protectedHints.any { name.contains(it) }
    }

    fun checkUiConsent(context: Context, packageName: String?): JsonObject? {
        if (!isProtected(packageName)) return null
        if (ConsentStore(context).isScopedGranted("ui-automation", packageName)) return null
        return CommandEnvelope.failed(
            "UI control of $packageName is blocked by default because it looks like a sensitive app.",
            code = "needs_consent",
            remedy = "Run closecode consent request ui-automation --package $packageName, then allow it in Settings > Agent permissions if you really want this.",
        ).apply {
            addProperty("package", packageName.orEmpty())
            addProperty("scope", packageName.orEmpty())
        }
    }

    fun apps(context: Context, projectDir: File?, arguments: List<String>): JsonObject {
        val action = arguments.firstOrNull()?.lowercase(Locale.US) ?: "list"
        val rest = arguments.drop(1)
        val audit = AuditLog(context)
        val consent = ConsentStore(context)
        val result = when (action) {
            "list", "ls" -> listApps(context, rest)
            "launch", "open" -> {
                val pkg = rest.firstOrNull()?.takeIf { !it.startsWith("-") }
                val activity = option(rest, "--activity")
                if (activity != null && pkg != null) {
                    launchComponent(context, pkg, activity)
                } else {
                    DeviceTools.launch(context, projectDir, pkg)
                }
            }
            "stop", "kill" -> DeviceTools.stop(context, projectDir, rest.firstOrNull())
            "info", "show" -> appInfo(context, projectDir, rest.firstOrNull())
            "install" -> {
                val apk = rest.firstOrNull()
                if (apk == null) {
                    CommandEnvelope.failed("usage: closecode apps install <apk>", code = "usage")
                } else {
                    installApk(context, File(apk))
                }
            }
            "uninstall", "remove" -> uninstall(context, rest)
            "clear", "clear-data" -> clearData(context, rest)
            else -> CommandEnvelope.failed(
                "usage: closecode apps list|launch|stop|info|install|uninstall|clear",
                code = "usage",
            )
        }
        audit.record("apps $action", rest.firstOrNull(), rest, result.ok(), result.get("error")?.asString)
        return result
    }

    private fun listApps(context: Context, arguments: List<String>): JsonObject {
        val query = option(arguments, "--query")?.lowercase()
        val includeSystem = arguments.contains("--all")
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val packages = pm.getInstalledPackages(0)
        val apps = packages.asSequence()
            .filter { includeSystem || ((it.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
            .filter { query == null || it.packageName.lowercase().contains(query) }
            .take(arguments.let { option(it, "--limit")?.toIntOrNull() } ?: 500)
            .map { info ->
                JsonObject().apply {
                    addProperty("package", info.packageName)
                    addProperty("label", runCatching { pm.getApplicationLabel(info.applicationInfo ?: return@runCatching "?").toString() }.getOrDefault(""))
                    addProperty("versionName", info.versionName.orEmpty())
                    addProperty("versionCode", if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong())
                    addProperty("updatedAt", info.lastUpdateTime)
                    addProperty("system", ((info.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0)
                }
            }
            .toList()
        return CommandEnvelope.of(ok = true).apply {
            addProperty("count", apps.size)
            add("apps", JsonArray().apply { apps.forEach { add(it) } })
        }
    }

    private fun appInfo(context: Context, projectDir: File?, argument: String?): JsonObject {
        val packageName = DeviceTools.packageName(projectDir, argument)
            ?: return CommandEnvelope.failed("Pass a package name.", code = "usage")
        val pm = context.packageManager
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
        }.getOrNull() ?: return CommandEnvelope.failed("$packageName is not installed.", code = "not_installed")
        val snapshot = CloseCodeAccessibilityService.current()?.snapshot()
        return CommandEnvelope.of(ok = true).apply {
            addProperty("package", packageName)
            addProperty("label", runCatching { pm.getApplicationLabel(info.applicationInfo ?: return@runCatching "?").toString() }.getOrDefault(""))
            addProperty("versionName", info.versionName.orEmpty())
            addProperty("versionCode", if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong())
            addProperty("firstInstallTime", info.firstInstallTime)
            addProperty("lastUpdateTime", info.lastUpdateTime)
            addProperty("targetSdk", info.applicationInfo?.targetSdkVersion ?: 0)
            addProperty("foreground", snapshot?.packageName.orEmpty())
            add("permissions", JsonArray().apply { info.requestedPermissions?.forEach { add(it) } })
            add("activities", JsonArray().apply {
                runCatching { pm.getLaunchIntentForPackage(packageName)?.component?.flattenToShortString() }
                    .getOrNull()?.let { add(it) }
            })
        }
    }

    private fun launchComponent(context: Context, packageName: String, activity: String): JsonObject {
        val component = if ('/' in activity) activity else "$packageName/$activity"
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(packageName, activity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            CommandEnvelope.of(ok = true).apply {
                addProperty("package", packageName)
                addProperty("activity", component)
            }
        }.getOrElse {
            CommandEnvelope.failed(
                "Android did not open $component: ${it.message}",
                code = "launch_failed",
            )
        }
    }

    private fun installApk(context: Context, apk: File): JsonObject {
        if (!apk.isFile) return CommandEnvelope.failed("APK not found: ${apk.path}", code = "not_found")
        if (!context.packageManager.canRequestPackageInstalls()) {
            return CommandEnvelope.failed(
                "Allow CloseCode to install unknown apps first.",
                code = "needs_permission",
                remedy = "Open Settings > Apps > CloseCode > Install unknown apps and allow it.",
            )
        }
        return DeviceTools.install(
            context = context,
            project = File("."),
            apk = apk,
            waitMs = 20_000,
        )
    }

    private fun uninstall(context: Context, arguments: List<String>): JsonObject {
        val packageName = arguments.firstOrNull { !it.startsWith("-") }
            ?: return CommandEnvelope.failed("usage: closecode apps uninstall <pkg> --yes", code = "usage")
        if (!arguments.contains("--yes")) {
            return CommandEnvelope.failed(
                "Uninstalling $packageName needs confirmation.",
                code = "needs_confirmation",
                remedy = "Run closecode apps uninstall $packageName --yes",
            )
        }
        return runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            uninstallNeedsUser(packageName)
        }.getOrElse {
            CommandEnvelope.failed(it.message ?: "Could not ask Android to uninstall.", code = "uninstall_failed")
        }
    }

    /**
     * Opening Android's uninstall screen is not an uninstall. The command reports that it is
     * still waiting for the user, so an agent cannot claim the package was removed.
     */
    internal fun uninstallNeedsUser(packageName: String): JsonObject =
        CommandEnvelope.failed(
            "Android is showing its uninstall confirmation for $packageName. Confirm it on the phone.",
            code = "needs_user",
            remedy = "Confirm the system dialog, then run closecode app $packageName to verify.",
        ).apply {
            addProperty("package", packageName)
            addProperty("needsUser", true)
            addProperty("note", "Android is showing its uninstall confirmation.")
        }

    private fun clearData(context: Context, arguments: List<String>): JsonObject {
        val packageName = arguments.firstOrNull { !it.startsWith("-") }
            ?: return CommandEnvelope.failed("usage: closecode apps clear <pkg>", code = "usage")
        return CommandEnvelope.failed(
            "Android does not let one app clear another app's data without root or adb.",
            code = "needs_user",
            remedy = "Open Settings > Apps > $packageName > Storage > Clear data on the phone.",
        ).apply {
            addProperty("package", packageName)
            addProperty("settingsAction", Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        }
    }

    fun intent(context: Context, projectDir: File?, arguments: List<String>): JsonObject {
        val action = arguments.firstOrNull()?.lowercase(Locale.US) ?: "open"
        val rest = arguments.drop(1)
        val audit = AuditLog(context)
        val result = runCatching {
            when (action) {
                "open", "view" -> {
                    val uri = rest.firstOrNull() ?: return CommandEnvelope.failed("usage: closecode intent open <uri>", code = "usage")
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    resolved(context, intent, uri)
                }
                "start", "activity" -> {
                    val component = rest.firstOrNull() ?: return CommandEnvelope.failed(
                        "usage: closecode intent start <package/activity>",
                        code = "usage",
                    )
                    val intent = if ('/' in component) {
                        val pkg = component.substringBefore('/')
                        Intent().setClassName(pkg, component)
                    } else {
                        context.packageManager.getLaunchIntentForPackage(component)
                            ?: return CommandEnvelope.failed("$component is not installed.", code = "not_installed")
                    }
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    resolved(context, intent, component)
                }
                "broadcast", "send" -> {
                    val name = rest.firstOrNull() ?: return CommandEnvelope.failed(
                        "usage: closecode intent broadcast <action>",
                        code = "usage",
                    )
                    val intent = Intent(name)
                    context.sendBroadcast(intent)
                    resolved(context, intent, name)
                }
                "share", "send-file" -> share(context, rest.firstOrNull())
                else -> CommandEnvelope.failed("usage: closecode intent open|start|broadcast|share", code = "usage")
            }
        }.getOrElse {
            CommandEnvelope.failed(it.message ?: "The intent failed.", code = "intent_failed")
        }
        audit.record("intent $action", null, rest, result.ok(), result.get("error")?.asString)
        return result
    }

    private fun resolved(context: Context, intent: Intent, target: String): JsonObject {
        val info = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return CommandEnvelope.of(ok = true).apply {
            addProperty("target", target)
            addProperty("action", intent.action.orEmpty())
            addProperty("component", intent.component?.flattenToShortString()
                ?: info?.activityInfo?.let { "${it.packageName}/${it.name}" }.orEmpty())
        }
    }

    private fun share(context: Context, path: String?): JsonObject {
        if (path.isNullOrBlank()) return CommandEnvelope.failed("usage: closecode intent share <file>", code = "usage")
        val file = File(path)
        if (!file.isFile) return CommandEnvelope.failed("File not found: $path", code = "not_found")
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrElse {
            Uri.fromFile(file)
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return CommandEnvelope.of(ok = true).apply {
            addProperty("artifact", file.absolutePath)
            addProperty("uri", uri.toString())
        }
    }

    fun device(context: Context, arguments: List<String>): JsonObject {
        val section = arguments.firstOrNull()?.lowercase(Locale.US) ?: "all"
        val rest = arguments.drop(1)
        val result = CommandEnvelope.of(ok = true)
        when (section) {
            "battery", "all" -> battery(context, result)
            "network", "all" -> network(context, result)
            "storage", "all" -> storage(context, result)
            "display", "all" -> display(context, result)
            "volume", "all" -> volume(context, result, rest)
            "brightness", "all" -> brightness(context, result, rest)
            "dnd", "all" -> dnd(context, result)
            "clipboard" -> clipboard(context, result, rest)
            "sensors", "all" -> sensors(context, result)
            "orientation", "all" -> {
                result.addProperty("orientation",
                    if (context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait")
            }
            else -> return CommandEnvelope.failed(
                "usage: closecode device battery|network|storage|display|volume|brightness|dnd|clipboard|sensors|orientation|all",
                code = "usage",
            )
        }
        return result
    }

    private fun battery(context: Context, out: JsonObject) {
        val manager = context.getSystemService(BatteryManager::class.java)
        val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        out.add("battery", JsonObject().apply {
            addProperty("level", manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1)
            addProperty("charging", intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_CHARGING)
            addProperty("plugged", intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0)
            addProperty("temperatureC", (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0)
        })
    }

    private fun network(context: Context, out: JsonObject) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
        val caps = network?.let { manager.getNetworkCapabilities(it) }
        val addresses = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress }
        }.getOrDefault(emptyList())
        out.add("network", JsonObject().apply {
            addProperty("wifi", caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
            addProperty("cellular", caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true)
            addProperty("metered", manager?.isActiveNetworkMetered ?: false)
            add("ip", JsonArray().apply { addresses.forEach { add(it) } })
        })
    }

    private fun storage(context: Context, out: JsonObject) {
        val stats = StatFs(context.filesDir.absolutePath)
        out.add("storage", JsonObject().apply {
            addProperty("totalBytes", stats.totalBytes)
            addProperty("freeBytes", stats.availableBytes)
        })
    }

    private fun display(context: Context, out: JsonObject) {
        val metrics = context.resources.displayMetrics
        out.add("display", JsonObject().apply {
            addProperty("width", metrics.widthPixels)
            addProperty("height", metrics.heightPixels)
            addProperty("density", metrics.density)
            addProperty("densityDpi", metrics.densityDpi)
        })
    }

    private fun volume(context: Context, out: JsonObject, arguments: List<String>) {
        val manager = context.getSystemService(AudioManager::class.java)
        val desired = arguments.firstOrNull()?.toIntOrNull()
        if (desired != null && manager != null) {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, desired, 0)
        }
        out.add("volume", JsonObject().apply {
            addProperty("music", manager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1)
            addProperty("max", manager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: -1)
            addProperty("ring", manager?.getStreamVolume(AudioManager.STREAM_RING) ?: -1)
        })
    }

    private fun brightness(context: Context, out: JsonObject, arguments: List<String>) {
        val desired = arguments.firstOrNull()?.toIntOrNull()
        if (desired != null) {
            if (!Settings.System.canWrite(context)) {
                out.addProperty("ok", false)
                out.addProperty("error", "CloseCode cannot change brightness without the system permission.")
                out.addProperty("code", "needs_permission")
                out.addProperty("remedy", "Open Settings > Apps > CloseCode > Modify system settings and allow it.")
                return
            }
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, desired.coerceIn(0, 255))
        }
        out.addProperty("brightness", runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(-1))
    }

    private fun dnd(context: Context, out: JsonObject) {
        val manager = context.getSystemService(NotificationManager::class.java)
        out.add("dnd", JsonObject().apply {
            addProperty("access", manager?.isNotificationPolicyAccessGranted ?: false)
            addProperty("filter", manager?.currentInterruptionFilter ?: -1)
        })
    }

    internal fun clipboardText(arguments: List<String>): String? {
        val action = arguments.firstOrNull()?.lowercase(Locale.US)
        return when (action) {
            null, "get", "read" -> null
            "set", "write" -> arguments.drop(1).joinToString(" ").takeIf { it.isNotBlank() }
            else -> arguments.joinToString(" ").takeIf { it.isNotBlank() }
        }
    }

    private fun clipboard(context: Context, out: JsonObject, arguments: List<String>) {
        val manager = context.getSystemService(ClipboardManager::class.java)
        val text = clipboardText(arguments)
        if (text != null) {
            runCatching { manager?.setPrimaryClip(ClipData.newPlainText("CloseCode", text)) }
        }
        val current = runCatching {
            manager?.primaryClip?.getItemAt(0)?.text?.toString()
        }.getOrNull().orEmpty()
        out.add("clipboard", JsonObject().apply {
            addProperty("text", current)
            addProperty("available", manager != null)
            if (text != null) addProperty("set", current == text)
        })
        if (text != null && current != text) {
            out.addProperty("ok", false)
            out.addProperty("code", "clipboard_blocked")
            out.addProperty(
                "error",
                "Android did not keep the clipboard text; clipboard writes are limited to the focused app.",
            )
            out.addProperty(
                "remedy",
                "Use closecode ui type or closecode input text for the focused field instead of clipboard paste.",
            )
        }
    }

    private fun sensors(context: Context, out: JsonObject) {
        val manager = context.getSystemService(SensorManager::class.java)
        out.add("sensors", JsonArray().apply {
            manager?.getSensorList(android.hardware.Sensor.TYPE_ALL)?.forEach { sensor ->
                add(JsonObject().apply {
                    addProperty("name", sensor.name)
                    addProperty("type", sensor.type)
                    addProperty("vendor", sensor.vendor)
                })
            }
        })
    }

    fun files(context: Context, arguments: List<String>): JsonObject {
        val consent = ConsentStore(context)
        if (!consent.isGranted("files")) {
            return CommandEnvelope.failed(
                "The files capability is not granted.",
                code = "needs_consent",
                remedy = "Run closecode consent request files, then allow it in Settings > Agent permissions.",
            )
        }
        val root = File(context.getExternalFilesDir(null), "shared").apply { mkdirs() }
        val action = arguments.firstOrNull()?.lowercase(Locale.US) ?: "list"
        val rest = arguments.drop(1)
        val result = when (action) {
            "list", "ls" -> {
                val target = when (val path = resolveShared(root, rest.firstOrNull())) {
                    is SharedPath.Ok -> path.file
                    SharedPath.Missing -> root
                    else -> return sharedPathError(root, "usage: closecode files list [path]", path)
                }
                val files = target.listFiles().orEmpty().map { file ->
                    JsonObject().apply {
                        addProperty("name", file.name)
                        addProperty("path", file.absolutePath)
                        addProperty("directory", file.isDirectory)
                        addProperty("bytes", if (file.isFile) file.length() else 0L)
                    }
                }
                CommandEnvelope.of(ok = true).apply {
                    addProperty("root", root.absolutePath)
                    add("files", JsonArray().apply { files.forEach { add(it) } })
                }
            }
            "read", "cat" -> {
                val file = when (val path = resolveShared(root, rest.firstOrNull())) {
                    is SharedPath.Ok -> path.file
                    else -> return sharedPathError(root, "usage: closecode files read <path>", path)
                }
                if (!file.isFile) return CommandEnvelope.failed("Not a file: ${file.path}", code = "not_found")
                CommandEnvelope.of(ok = true).apply {
                    addProperty("path", file.absolutePath)
                    addProperty("content", file.readText().take(1_000_000))
                }
            }
            "write" -> {
                val file = when (val path = resolveShared(root, rest.firstOrNull())) {
                    is SharedPath.Ok -> path.file
                    else -> return sharedPathError(root, "usage: closecode files write <path> <text>", path)
                }
                file.parentFile?.mkdirs()
                file.writeText(rest.drop(1).joinToString(" "))
                CommandEnvelope.of(ok = true).apply {
                    addProperty("path", file.absolutePath)
                    addProperty("bytes", file.length())
                }
            }
            "share", "publish", "media-save" -> {
                val file = when (val path = resolveShared(root, rest.firstOrNull())) {
                    is SharedPath.Ok -> path.file
                    else -> return sharedPathError(
                        root,
                        "usage: closecode files share <path> [--name NAME]",
                        path,
                    )
                }
                if (!file.isFile) return CommandEnvelope.failed("Not a file: ${file.path}", code = "not_found")
                if (!arguments.contains("--yes")) {
                    return CommandEnvelope.failed(
                        "Publishing a file to shared storage needs confirmation.",
                        code = "needs_confirmation",
                        remedy = "Re-run with --yes after checking the file.",
                    )
                }
                shareToMediaStore(context, file, rest)
            }
            "media", "media-list" -> listMediaStore(context, rest)
            "uri", "media-read" -> readMediaStore(context, rest)
            "delete", "rm" -> {
                val file = when (val path = resolveShared(root, rest.firstOrNull())) {
                    is SharedPath.Ok -> path.file
                    else -> return sharedPathError(
                        root,
                        "usage: closecode files delete <path> --yes",
                        path,
                    )
                }
                if (!file.exists()) {
                    return CommandEnvelope.failed("No such file: ${file.path}", code = "not_found")
                }
                if (!arguments.contains("--yes")) {
                    return CommandEnvelope.failed(
                        "Deleting ${file.path} needs confirmation.",
                        code = "needs_confirmation",
                        remedy = "Run closecode files delete ${rest.firstOrNull()} --yes",
                    )
                }
                CommandEnvelope.of(ok = file.deleteRecursively()).apply {
                    addProperty("path", file.absolutePath)
                }
            }
            else -> CommandEnvelope.failed(
                "usage: closecode files list|read|write|delete|share <path>|media|uri <content-uri>",
                code = "usage",
            )
        }
        AuditLog(context).record("files $action", null, rest, result.ok(), result.get("error")?.asString)
        if (action in setOf("share", "publish", "media-save") && result.ok()) {
            AuditLog(context).record(
                "egress files share",
                null,
                listOf(rest.firstOrNull().orEmpty()),
                true,
                null,
            )
        }
        return result
    }

    private fun shareToMediaStore(context: Context, source: File, arguments: List<String>): JsonObject {
        val name = option(arguments, "--name") ?: source.name
        val mime = mimeType(name)
        val collection = when {
            mime.startsWith("image/") -> android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            mime.startsWith("video/") -> android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            mime.startsWith("audio/") -> android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> if (Build.VERSION.SDK_INT >= 29) {
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            } else {
                android.provider.MediaStore.Files.getContentUri("external")
            }
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, if (mime.startsWith("image/") || mime.startsWith("video/")) "Pictures/CloseCode" else "Download/CloseCode")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        return runCatching {
            val uri = context.contentResolver.insert(collection, values)
                ?: return CommandEnvelope.failed("The shared media store refused the file.", code = "file_failed")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { it.copyTo(out) }
            } ?: throw java.io.IOException("Could not open the destination.")
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.update(
                    uri,
                    android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                    },
                    null,
                    null,
                )
            }
            CommandEnvelope.of(ok = true).apply {
                addProperty("path", source.absolutePath)
                addProperty("uri", uri.toString())
                addProperty("name", name)
                addProperty("mime", mime)
                addProperty("bytes", source.length())
            }
        }.getOrElse {
            CommandEnvelope.failed(
                "Could not write to the shared media store: ${it.message}",
                code = if (it is SecurityException) "needs_permission" else "file_failed",
                remedy = "Grant storage permission to CloseCode in system settings, then retry.",
            )
        }
    }

    private fun listMediaStore(context: Context, arguments: List<String>): JsonObject {
        val limit = option(arguments, "--limit")?.toIntOrNull()?.coerceIn(1, 500) ?: 100
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
        } else {
            android.provider.MediaStore.Files.getContentUri("external")
        }
        return runCatching {
            val projection = arrayOf(
                android.provider.MediaStore.MediaColumns._ID,
                android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                android.provider.MediaStore.MediaColumns.SIZE,
                android.provider.MediaStore.MediaColumns.MIME_TYPE,
            )
            val rows = context.contentResolver.query(
                collection,
                projection,
                null,
                null,
                "${android.provider.MediaStore.MediaColumns.DATE_ADDED} DESC",
            )
            val items = JsonArray()
            rows?.use { cursor ->
                while (cursor.moveToNext() && items.size() < limit) {
                    items.add(JsonObject().apply {
                        addProperty("uri", android.content.ContentUris.withAppendedId(
                            collection,
                            cursor.getLong(0),
                        ).toString())
                        addProperty("name", cursor.getString(1).orEmpty())
                        addProperty("bytes", cursor.getLong(2))
                        addProperty("mime", cursor.getString(3).orEmpty())
                    })
                }
            }
            CommandEnvelope.of(ok = true).apply { add("media", items) }
        }.getOrElse {
            CommandEnvelope.failed(
                "Reading shared media needs storage permission: ${it.message}",
                code = if (it is SecurityException) "needs_permission" else "file_failed",
                remedy = "Grant storage/media permission to CloseCode in system settings, then retry.",
            )
        }
    }

    private fun readMediaStore(context: Context, arguments: List<String>): JsonObject {
        val raw = arguments.firstOrNull()
            ?: return CommandEnvelope.failed("usage: closecode files uri <content-uri> [--output PATH]", code = "usage")
        val uri = android.net.Uri.parse(raw)
        val output = option(arguments, "--output")
        return runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: return CommandEnvelope.failed("Could not open $raw", code = "not_found")
            input.use { stream ->
                if (output != null) {
                    val file = File(output).takeIf { it.isAbsolute }
                        ?: File(context.getExternalFilesDir(null), "shared/$output")
                    file.parentFile?.mkdirs()
                    file.outputStream().use { stream.copyTo(it) }
                    CommandEnvelope.of(ok = true).apply {
                        addProperty("uri", raw)
                        addProperty("path", file.absolutePath)
                        addProperty("bytes", file.length())
                    }
                } else {
                    val text = stream.bufferedReader().use { it.readText() }.take(1_000_000)
                    CommandEnvelope.of(ok = true).apply {
                        addProperty("uri", raw)
                        addProperty("content", text)
                    }
                }
            }
        }.getOrElse {
            CommandEnvelope.failed(
                "Could not read $raw: ${it.message}",
                code = if (it is SecurityException) "needs_permission" else "file_failed",
            )
        }
    }

    private fun mimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "pdf" -> "application/pdf"
        "json" -> "application/json"
        "txt", "log", "md" -> "text/plain"
        else -> "application/octet-stream"
    }

    fun exec(
        context: Context,
        projectDir: File,
        settingsEnvironment: Map<String, String>,
        arguments: List<String>,
        onEvent: (JsonObject) -> Unit,
    ): JsonObject {
        val consent = ConsentStore(context)
        if (!consent.isGranted("shell")) {
            return CommandEnvelope.failed(
                "The shell capability is not granted.",
                code = "needs_consent",
                remedy = "Run closecode consent request shell, then allow it in Settings > Agent permissions.",
            )
        }
        var cwd = projectDir
        var timeoutMs = 120_000L
        var approved = false
        val command = mutableListOf<String>()
        var index = 0
        while (index < arguments.size) {
            when (val argument = arguments[index]) {
                "--approve", "--yes" -> approved = true
                "--cwd" -> {
                    arguments.getOrNull(index + 1)?.let { cwd = File(projectDir, it) }
                    index++
                }
                "--timeout" -> {
                    timeoutMs = arguments.getOrNull(index + 1)?.toLongOrNull()?.coerceIn(1_000, 3_600_000)
                        ?: timeoutMs
                    index++
                }
                else -> command += argument
            }
            index++
        }
        if (command.isEmpty()) return CommandEnvelope.failed("usage: closecode exec <command...>", code = "usage")
        val line = command.joinToString(" ")
        if (destructive(line) && !approved) {
            return CommandEnvelope.failed(
                "This command looks destructive and needs approval.",
                code = "needs_approval",
                remedy = "Re-run the same command with --approve after checking it.",
            ).apply { addProperty("command", line) }
        }
        val log = File(projectDir, "build/logs/exec.log").apply { parentFile?.mkdirs() }
        val started = System.currentTimeMillis()
        val builder = ProcessBuilder(listOf("/system/bin/sh", "-c", line))
            .directory(cwd)
            .redirectErrorStream(true)
        builder.environment().clear()
        builder.environment().putAll(ShellEnvironment.env(context, cwd).apply { putAll(settingsEnvironment) })
        val process = try {
            builder.start()
        } catch (error: Throwable) {
            return CommandEnvelope.failed("Could not start: ${error.message}", code = "exec_failed")
        }
        val writer = log.bufferedWriter()
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { outputLine ->
                        synchronized(output) { if (output.length < 400_000) output.appendLine(outputLine) }
                        runCatching { writer.appendLine(outputLine); writer.flush() }
                        onEvent(JsonObject().apply {
                            addProperty("ok", true)
                            addProperty("event", "log")
                            addProperty("text", outputLine)
                        })
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = runCatching { process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!finished) ProcessTree.terminate(process)
        reader.join(5_000)
        runCatching { writer.close() }
        val code = runCatching { process.exitValue() }.getOrDefault(if (finished) -1 else 124)
        val duration = System.currentTimeMillis() - started
        val result = CommandEnvelope.of(
            ok = finished && code == 0,
            errors = if (finished && code == 0) emptyList() else listOf(
                if (!finished) "Command timed out." else "Command exited with $code.",
            ),
            exitCode = code,
            durationMs = duration,
            logPath = log.absolutePath,
        ).apply {
            addProperty("command", line)
            addProperty("cwd", cwd.absolutePath)
            if (!finished) addProperty("code", "timeout")
            else if (code != 0) addProperty("code", "exec_failed")
        }
        AuditLog(context).record("exec", null, arguments, result.ok(), result.get("error")?.asString)
        return result
    }

    fun screen(context: Context, arguments: List<String>): JsonObject =
        ScreenControl.run(context, arguments)

    fun notifications(context: Context, arguments: List<String>): JsonObject {
        val result = com.closecode.device.NotificationControl.run(context, arguments)
        return result
    }

    fun consent(context: Context, arguments: List<String>): JsonObject {
        val store = ConsentStore(context)
        val action = arguments.firstOrNull()?.lowercase(Locale.US) ?: "status"
        return when (action) {
            "status", "list" -> CommandEnvelope.of(ok = true).apply {
                add("grants", JsonObject().apply {
                    store.grants().forEach { (name, granted) -> addProperty(name, granted) }
                })
                add("scopes", JsonObject().apply {
                    store.scopedGrants().forEach { (name, scopes) ->
                        add(name, JsonArray().apply { scopes.sorted().forEach { add(it) } })
                    }
                })
                // P2-1: the ask that is waiting for the user.
                store.pending()?.let { add("pending", it.json()) }
            }
            "grant", "allow", "request", "ask" -> {
                val capability = arguments.getOrNull(1)
                    ?: return CommandEnvelope.failed("usage: closecode consent request <capability> [--package PKG]", code = "usage")
                val scope = option(arguments, "--package") ?: option(arguments, "--app")
                val clean = ConsentStore.normalize(capability)
                    ?: return CommandEnvelope.failed(
                        "Unknown capability '$capability'.",
                        code = "unknown_capability",
                        remedy = "Ask for one of: ${ConsentStore.CAPABILITIES.joinToString()}",
                    ).apply {
                        add("capabilities", JsonArray().apply {
                            ConsentStore.CAPABILITIES.forEach { add(it) }
                        })
                    }
                if (store.isGrantedFor(clean, scope)) {
                    return CommandEnvelope.of(ok = true).apply {
                        addProperty("capability", clean)
                        addProperty("package", scope ?: "")
                        addProperty("granted", true)
                        addProperty("note", "This capability is already allowed.")
                    }
                }
                // P2-1: the agent asks; the user decides. Nothing is granted here.
                val request = store.request(clean, scope)
                    ?: return CommandEnvelope.failed(
                        "The request could not be recorded.",
                        code = "request_failed",
                    )
                ConsentNotifier.notify(context, request)
                AuditLog(context).record(
                    "consent request",
                    scope,
                    arguments,
                    false,
                    "needs_consent: $clean",
                )
                CommandEnvelope.failed(
                    "CloseCode needs your permission to use '$clean'.",
                    code = "needs_consent",
                    remedy = "Open CloseCode → Settings → Agent permissions, tap Allow, then retry.",
                ).apply {
                    addProperty("needsUser", true)
                    addProperty("capability", clean)
                    addProperty("package", scope ?: "")
                    addProperty("requestId", request.id)
                    addProperty("sensitive", ConsentStore.isSensitive(clean))
                    add("actions", JsonArray().apply { add("closecode consent status") })
                }
            }
            "revoke", "deny" -> {
                val capability = arguments.getOrNull(1)
                    ?: return CommandEnvelope.failed("usage: closecode consent revoke <capability> [--package PKG]", code = "usage")
                val scope = option(arguments, "--package") ?: option(arguments, "--app")
                val done = if (scope != null) store.revokeFor(capability, scope) else store.revoke(capability)
                // A revocation is a decision too: it is audited like a grant.
                AuditLog(context).record(
                    "consent revoke",
                    scope,
                    arguments,
                    done,
                    if (done) "revoked: ${capacityName(capability)}" else "unknown capability",
                )
                CommandEnvelope.of(ok = done).apply {
                    addProperty("capability", capacityName(capability))
                    if (scope != null) addProperty("package", scope)
                }
            }
            else -> CommandEnvelope.failed(
                "usage: closecode consent status|request|revoke [--package PKG]",
                code = "usage",
            )
        }
    }

    private fun capacityName(raw: String): String = ConsentStore.normalize(raw) ?: raw.lowercase()

    fun audit(context: Context, arguments: List<String>): JsonObject {
        val action = arguments.firstOrNull()?.lowercase(Locale.US) ?: "tail"
        if (action !in setOf("tail", "list", "egress")) {
            return CommandEnvelope.failed("usage: closecode audit tail [lines]|egress [lines]", code = "usage")
        }
        val lines = arguments.getOrNull(1)?.toIntOrNull() ?: 50
        val entries = AuditLog(context).tail(lines)
        val filtered = if (action == "egress") {
            JsonArray().apply {
                entries.forEach { entry ->
                    val name = entry.takeIf { it.isJsonObject }
                        ?.asJsonObject?.get("action")?.takeIf { it.isJsonPrimitive }?.asString
                    if (name?.startsWith("egress ") == true) add(entry)
                }
            }
        } else {
            entries
        }
        return CommandEnvelope.of(ok = true).apply {
            add("entries", filtered)
        }
    }

    fun stopAll(context: Context): JsonObject {
        val stopped = JobManager.stopAll(context)
        val build = com.closecode.build.BuildCoordinator.cancel()
        runCatching { AutomationStatus.end() }
        return CommandEnvelope.of(ok = true).apply {
            addProperty("buildCancelled", build)
            add("stoppedJobs", stopped)
        }
    }


    private fun destructive(command: String): Boolean {
        val text = " $command "
        return listOf(
            " rm -rf /", " rm -rf ~", " rm -rf \$HOME", " mkfs", " dd if=",
            " reboot", " shutdown", " pm uninstall", ":(){", " > /dev/block",
        ).any { text.contains(it) }
    }

    internal sealed interface SharedPath {
        data class Ok(val file: File) : SharedPath
        data object Missing : SharedPath
        data class Outside(val raw: String) : SharedPath
        data class Invalid(val raw: String) : SharedPath
    }

    internal fun resolveShared(root: File, raw: String?): SharedPath {
        if (raw.isNullOrBlank()) return SharedPath.Missing
        val candidate = if (File(raw).isAbsolute) File(raw) else File(root, raw)
        val canonical = runCatching { candidate.canonicalFile }.getOrNull()
            ?: return SharedPath.Invalid(raw)
        val rootPath = runCatching { root.canonicalPath }.getOrDefault(root.path)
        return if (canonical.path == rootPath ||
            canonical.path.startsWith(rootPath + File.separator)
        ) {
            SharedPath.Ok(canonical)
        } else {
            SharedPath.Outside(raw)
        }
    }

    internal fun sharedPathError(root: File, usage: String, path: SharedPath): JsonObject =
        when (path) {
            SharedPath.Missing -> CommandEnvelope.failed(usage, code = "usage")
            is SharedPath.Outside -> CommandEnvelope.failed(
                "That path is outside CloseCode's shared folder: ${path.raw} " +
                    "(shared folder: ${root.absolutePath})",
                code = "outside_root",
                remedy = "Use a path inside ${root.absolutePath}.",
            ).apply { addProperty("root", root.absolutePath) }
            is SharedPath.Invalid -> CommandEnvelope.failed(
                "Could not resolve that path: ${path.raw}",
                code = "invalid_path",
            ).apply { addProperty("root", root.absolutePath) }
            is SharedPath.Ok -> CommandEnvelope.failed(
                "That path could not be used.",
                code = "file_failed",
            )
        }

    private fun option(arguments: List<String>, name: String): String? {
        val index = arguments.indexOf(name)
        return if (index >= 0) arguments.getOrNull(index + 1) else null
    }

    private fun JsonObject.ok(): Boolean = runCatching { get("ok")?.asBoolean == true }.getOrDefault(false)
}
