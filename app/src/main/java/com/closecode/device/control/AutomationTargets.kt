package com.closecode.device.control

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.closecode.MainActivity
import com.closecode.build.BuildSetup
import com.closecode.device.DeviceTools
import com.closecode.ui.project.ProjectRepository
import com.closecode.ui.settings.KeyValueStore
import com.closecode.ui.settings.SharedPreferencesKeyValueStore
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One installed app the user can choose as the AI's target. */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
)

/** The app the user chose for one project. */
data class AutomationTarget(
    val packageName: String,
    val label: String,
    val projectPackage: String?,
    val selectedAt: Long,
)

/** A first-use ask waiting for the user. */
data class TargetRequest(
    val projectId: String,
    val projectName: String,
    val suggestedPackage: String?,
)

sealed class TargetResolution {
    data class Ready(val target: AutomationTarget) : TargetResolution()
    data class NeedsSelection(
        val projectId: String,
        val projectName: String,
        val suggestedPackage: String?,
    ) : TargetResolution()
    data class Uninstalled(
        val projectId: String,
        val projectName: String,
        val target: AutomationTarget,
    ) : TargetResolution()
}

/**
 * Per-project binding between a project and the app the agent may observe or control.
 *
 * This is not a capability grant: the existing consent rules still apply. It only answers
 * "which app did the user mean?" so a screenshot cannot silently capture whatever app
 * happens to be in front.
 */
object AutomationTargets {

    private const val TARGET_PREFIX = "automation.target."
    private const val REQUEST_KEY = "automation.request"

    private val storeLock = Any()
    private val _request = MutableStateFlow<TargetRequest?>(null)
    val request: StateFlow<TargetRequest?> = _request.asStateFlow()

    private fun store(context: Context): KeyValueStore = SharedPreferencesKeyValueStore(context)

    fun target(context: Context, projectId: String): AutomationTarget? = synchronized(storeLock) {
        val raw = store(context).getString(TARGET_PREFIX + projectId, null) ?: return null
        decodeTarget(raw)
    }

    fun resolve(context: Context, project: BuildSetup.Project): TargetResolution {
        val suggested = projectPackage(context, project)
        val saved = target(context, project.id)
            ?: return TargetResolution.NeedsSelection(project.id, project.name, suggested)
        if (!isInstalled(context, saved.packageName)) {
            return TargetResolution.Uninstalled(project.id, project.name, saved)
        }
        return TargetResolution.Ready(saved)
    }

    fun select(
        context: Context,
        projectId: String,
        projectPackage: String?,
        packageName: String,
    ): AutomationTarget {
        val target = AutomationTarget(
            packageName = packageName.trim(),
            label = labelOf(context, packageName.trim()).ifBlank { packageName.trim() },
            projectPackage = projectPackage?.takeIf { it.isNotBlank() },
            selectedAt = System.currentTimeMillis(),
        )
        synchronized(storeLock) {
            store(context).putString(TARGET_PREFIX + projectId, encodeTarget(target))
            store(context).remove(REQUEST_KEY)
        }
        _request.value = null
        TargetRequestNotifier.clear(context, projectId)
        return target
    }

    fun clear(context: Context, projectId: String) {
        synchronized(storeLock) {
            store(context).remove(TARGET_PREFIX + projectId)
        }
    }

    /** Opens the picker without posting a notification. */
    fun showPicker(
        context: Context,
        projectId: String,
        projectName: String,
        suggestedPackage: String?,
    ) {
        val request = TargetRequest(projectId, projectName, suggestedPackage)
        _request.value = request
        synchronized(storeLock) { store(context).putString(REQUEST_KEY, encodeRequest(request)) }
    }

    /** Records the agent's ask, shows the picker when possible, and notifies when backgrounded. */
    fun ask(
        context: Context,
        projectId: String,
        projectName: String,
        suggestedPackage: String?,
    ): TargetRequest {
        val current = _request.value
        if (current?.projectId == projectId) return current
        val request = TargetRequest(projectId, projectName, suggestedPackage)
        _request.value = request
        synchronized(storeLock) { store(context).putString(REQUEST_KEY, encodeRequest(request)) }
        TargetRequestNotifier.notify(context, request)
        return request
    }

    fun dismiss(context: Context, projectId: String) {
        if (_request.value?.projectId == projectId) _request.value = null
        synchronized(storeLock) { store(context).remove(REQUEST_KEY) }
        TargetRequestNotifier.clear(context, projectId)
    }

    /** Restores an ask after the process was recreated by the notification. */
    fun restore(context: Context) {
        if (_request.value != null) return
        val raw = synchronized(storeLock) { store(context).getString(REQUEST_KEY, null) } ?: return
        _request.value = decodeRequest(raw)
    }

    fun projectPackage(context: Context, project: BuildSetup.Project): String? {
        project.savedPackage?.takeIf { it.isNotBlank() }?.let { return it }
        val fromRecord = runCatching {
            val repository = ProjectRepository(context)
            repository.find(project.slug)?.let { repository.packageOf(it) }
        }.getOrNull()
        return fromRecord?.takeIf { it.isNotBlank() }
            ?: DeviceTools.packageName(project.directory, null)
    }

    fun isInstalled(context: Context, packageName: String): Boolean =
        runCatching { context.packageManager.getLaunchIntentForPackage(packageName) != null }
            .getOrDefault(false)

    fun labelOf(context: Context, packageName: String): String = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
        val application = info.applicationInfo ?: return@runCatching packageName
        pm.getApplicationLabel(application).toString()
    }.getOrDefault(packageName)

    /** Launchable apps, project app first when it is installed, then installed/user order. */
    fun installedApps(context: Context, suggestedPackage: String?): List<InstalledApp> {
        val pm = context.packageManager
        val packages = runCatching {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }.getOrDefault(emptyList())
        val apps = packages.asSequence()
            .filter { it.packageName != context.packageName }
            .filter { runCatching { pm.getLaunchIntentForPackage(it.packageName) != null }.getOrDefault(false) }
            .map { info ->
                val application = info.applicationInfo
                InstalledApp(
                    packageName = info.packageName,
                    label = application?.let {
                        runCatching { pm.getApplicationLabel(it).toString() }.getOrDefault(info.packageName)
                    } ?: info.packageName,
                    system = application?.let {
                        (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                    } ?: false,
                )
            }
            .distinctBy { it.packageName }
            .toList()
        val suggested = suggestedPackage?.takeIf { it.isNotBlank() }
        return apps.sortedWith(
            compareByDescending<InstalledApp> { suggested != null && it.packageName == suggested }
                .thenByDescending { !it.system }
                .thenBy { it.label.lowercase() }
                .thenBy { it.packageName },
        )
    }

    internal fun encodeTarget(target: AutomationTarget): String = JsonObject().apply {
        addProperty("package", target.packageName)
        addProperty("label", target.label)
        addProperty("projectPackage", target.projectPackage.orEmpty())
        addProperty("selectedAt", target.selectedAt)
    }.toString()

    internal fun decodeTarget(raw: String): AutomationTarget? = runCatching {
        val json = JsonParser.parseString(raw).asJsonObject
        val packageName = json.get("package")?.asString?.takeIf { it.isNotBlank() } ?: return null
        AutomationTarget(
            packageName = packageName,
            label = json.get("label")?.asString?.takeIf { it.isNotBlank() } ?: packageName,
            projectPackage = json.get("projectPackage")?.asString?.takeIf { it.isNotBlank() },
            selectedAt = json.get("selectedAt")?.asLong ?: 0L,
        )
    }.getOrNull()

    internal fun encodeRequest(request: TargetRequest): String = JsonObject().apply {
        addProperty("projectId", request.projectId)
        addProperty("projectName", request.projectName)
        addProperty("suggestedPackage", request.suggestedPackage.orEmpty())
    }.toString()

    internal fun decodeRequest(raw: String): TargetRequest? = runCatching {
        val json = JsonParser.parseString(raw).asJsonObject
        val projectId = json.get("projectId")?.asString?.takeIf { it.isNotBlank() } ?: return null
        TargetRequest(
            projectId = projectId,
            projectName = json.get("projectName")?.asString.orEmpty().ifBlank { projectId },
            suggestedPackage = json.get("suggestedPackage")?.asString?.takeIf { it.isNotBlank() },
        )
    }.getOrNull()
}

/** The notification that asks the user to pick an app while CloseCode is in the background. */
internal object TargetRequestNotifier {

    const val CHANNEL = "closecode-target-app"
    const val EXTRA_OPEN_TARGET = "closecode.open_target"

    fun notify(context: Context, request: TargetRequest) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    "AI target app",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Choose which app the AI may observe or control"
                },
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN_TARGET, request.projectId)
        val pending = PendingIntent.getActivity(
            context,
            idOf(request.projectId),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Choose the app for the AI")
            .setContentText("${request.projectName} needs a target app before it can continue.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "${request.projectName} wants to take a screenshot or control an app. " +
                        "Tap to choose the app once; CloseCode will remember it for this project.",
                ),
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(idOf(request.projectId), notification) }
    }

    fun clear(context: Context, projectId: String) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(idOf(projectId))
        }
    }

    private fun idOf(projectId: String): Int = "target-$projectId".hashCode()
}
