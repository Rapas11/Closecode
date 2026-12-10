package com.closecode.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closecode.build.PlatformStore
import com.closecode.build.ProjectPins
import com.closecode.build.SdkPlatforms
import com.closecode.build.SigningKeySource
import com.closecode.build.SigningStore
import com.closecode.ai.OpenCode
import com.closecode.ai.OpenCodeDefaults
import com.closecode.device.control.AuditLog
import com.closecode.device.control.ConsentStore
import com.closecode.tools.GradleToolsManifest
import com.closecode.tools.GradleToolsStore
import com.closecode.tools.InstalledJdk
import com.closecode.tools.JdkStore
import com.closecode.tools.NativeToolsStore
import com.closecode.tools.OptionalPacks
import com.closecode.tools.PythonPackRepair
import com.closecode.tools.ShellToolsManifest
import com.closecode.tools.ShellToolsStore
import com.closecode.ui.CcIcon
import com.closecode.ui.github.GitHubSessionProvider
import com.closecode.ui.project.ProjectRecord
import com.closecode.ui.theme.LocalPageColors
import com.closecode.ui.theme.Mono
import com.closecode.ui.theme.Sans
import com.google.gson.JsonObject
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LicensesText = """
Closecode is built on open-source software.

Kotlin and the Kotlin compiler are licensed under the Apache License 2.0. The Kotlin standard library and reflection libraries carry the same license.

The Android SDK platform files are used under the Android SDK License. The AndroidIDE build-tools archive is distributed by the AndroidIDE project; its aapt2 is used under the terms of that distribution.

The optional native tools use Android-native NDK and CMake archives distributed by the AndroidIDE project. The NDK and CMake retain their own upstream licenses.

The AndroidX, Jetpack Compose and Material libraries are licensed under the Apache License 2.0.

JGit is licensed under the Eclipse Distribution License 1.0 and the Eclipse Public License 1.0.

The R8 shrinker and the ECJ compiler are distributed under their respective open-source licenses. The APK signing library is licensed under the Apache License 2.0.

Gson is licensed under the Apache License 2.0. The XZ library is in the public domain. The Termux shell packages retain their own upstream licenses.

The downloadable icon packs keep their upstream licenses. Material Symbols is Copyright Google LLC and licensed under the Apache License 2.0. Lucide is licensed under the ISC License. Both packs are downloaded from the Closecode icon-pack host only when you tap Get.

Full license texts are available from each project's source distribution.
""".trimIndent()

internal val PrivacyText = """
Closecode keeps your projects, settings and signing keys on this phone. It does not create an account and does not send your source code anywhere by default.

GitHub: when you connect an account, the access token is stored in Android Keystore-backed encrypted preferences. Git operations send the token only to GitHub over HTTPS. Disconnecting removes it.

AI: the AI page runs OpenCode locally. Prompts and project files are sent only to the provider you configure inside OpenCode. Closecode does not proxy or retain them. The agent is set to work without asking: it may edit files and run commands on this phone by itself.

Build tools and SDK packages are downloaded directly from Google and the AndroidIDE project. Download requests reveal your IP address and user agent to those servers, as any download does. No analytics or crash-reporting service is contacted.

Debug logs and crash reports stay in app-private storage. Sharing a report is an explicit action; nothing is uploaded automatically.

Removing the app removes its private storage, including projects and signing keys. Exported APKs and any files you copied elsewhere are not affected.
""".trimIndent()

@Composable
internal fun SettingsPageScaffold(
    title: String,
    onBack: () -> Unit,
    /** The "…" button in the top right, for the actions that should not be a tap away. */
    menu: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalPageColors.current
    BackHandler(onBack = onBack)
    Column(
        Modifier
            .fillMaxSize()
            .background(c.mock.page)
            .statusBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            com.closecode.ui.components.DesignBackButton(onClick = onBack)
            Text(
                text = title,
                color = c.mock.text,
                fontSize = 18.sp,
                fontFamily = Sans,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            if (menu != null) {
                Box(
                    Modifier.size(34.dp),
                    contentAlignment = Alignment.Center,
                ) { menu() }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp)
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsInfoPage(title: String, body: String, onBack: () -> Unit) {
    SettingsPageScaffold(title = title, onBack = onBack) {
        body.split("\n\n").forEach { paragraph ->
            Text(
                text = paragraph,
                color = LocalPageColors.current.tx,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                fontFamily = Sans,
            )
        }
    }
}

@Composable
internal fun PageCard(content: @Composable ColumnScope.() -> Unit) {
    val c = LocalPageColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.mock.card)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
        content = content,
    )
}

@Composable
private fun PageAction(
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalPageColors.current
    Text(
        text = label,
        color = if (danger) c.mock.danger else c.mock.accent,
        fontSize = 12.sp,
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

/**
 * P2-1: the only place a capability becomes allowed.
 *
 * The agent may ask (`closecode consent request shell`), never grant. The ask appears here
 * and in a notification; the user taps Allow or Deny, and both decisions are audited.
 */
@Composable
internal fun AgentPermissionsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val store = remember(context) { ConsentStore(context) }
    var pending by remember { mutableStateOf(store.pending()) }
    var grants by remember { mutableStateOf(store.grants()) }
    var message by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        pending = store.pending()
        grants = store.grants()
    }

    SettingsPageScaffold(title = "Agent permissions", onBack = onBack) {
        Text(
            "The agent asks for these; you decide. Nothing is allowed without your tap here.",
            color = c.mock.muted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = Sans,
        )
        val request = pending
        if (request != null) {
            PageCard {
                Text(
                    "The agent asked for ${request.capability}",
                    color = c.mock.text,
                    fontSize = 14.sp,
                    fontFamily = Sans,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    request.scope?.let { "Scoped to $it." }
                        ?: "Applies to every app.",
                    color = c.mock.muted,
                    fontSize = 12.sp,
                    fontFamily = Sans,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PageAction("Allow") {
                        store.resolve(request, approved = true)
                        AuditLog(context).record(
                            "consent approve",
                            request.scope,
                            listOf(request.capability),
                            true,
                            "granted: ${request.capability}",
                        )
                        message = "${request.capability} is now allowed."
                        refresh()
                    }
                    PageAction("Deny", danger = true) {
                        store.resolve(request, approved = false)
                        AuditLog(context).record(
                            "consent deny",
                            request.scope,
                            listOf(request.capability),
                            false,
                            "denied: ${request.capability}",
                        )
                        message = "${request.capability} stays off."
                        refresh()
                    }
                }
            }
        }
        ConsentStore.CAPABILITIES.forEach { capability ->
            val allowed = grants[capability] == true
            PageCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            capability,
                            color = c.mock.text,
                            fontSize = 14.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            when {
                                allowed -> "Allowed"
                                ConsentStore.isSensitive(capability) ->
                                    "Not allowed · only you can turn this on"
                                else -> "Not allowed"
                            },
                            color = c.mock.muted,
                            fontSize = 12.sp,
                            fontFamily = Sans,
                        )
                    }
                    PageAction(if (allowed) "Revoke" else "Allow", danger = allowed) {
                        store.set(capability, allowed.not())
                        AuditLog(context).record(
                            if (allowed) "consent revoke" else "consent approve",
                            null,
                            listOf(capability),
                            true,
                            "${if (allowed) "revoked" else "granted"}: $capability",
                        )
                        message = "$capability is now ${if (allowed) "off" else "allowed"}."
                        refresh()
                    }
                }
            }
        }
        message?.let {
            Text(it, color = c.mock.muted, fontSize = 12.sp, fontFamily = Sans)
        }
    }
}

@Composable
internal fun CredentialsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val scope = rememberCoroutineScope()
    val githubSession = remember(context) { GitHubSessionProvider.of(context) }
    val github by githubSession.state.collectAsState()
    val signingStore = remember(context) { SigningStore(context) }
    var signing by remember { mutableStateOf(signingStore.selectedId()) }
    LaunchedEffect(githubSession) { githubSession.ensure() }
    SettingsPageScaffold(title = "Credentials", onBack = onBack) {
        PageCard {
            Text("GitHub", color = c.mock.text, fontSize = 14.sp, fontFamily = Sans, fontWeight = FontWeight.SemiBold)
            Text(
                if (github.signedIn) {
                    "Access token stored securely"
                } else if (github.checking) {
                    "Checking saved sign-in…"
                } else {
                    "Not connected"
                },
                color = c.mock.muted,
                fontSize = 13.sp,
                fontFamily = Sans,
            )
            if (github.signedIn) {
                PageAction("Disconnect GitHub", danger = true) {
                    scope.launch { githubSession.signOut() }
                }
            }
        }
        PageCard {
            Text("Signing", color = c.mock.text, fontSize = 14.sp, fontFamily = Sans, fontWeight = FontWeight.SemiBold)
            Text(
                text = signingStore.allKeys().firstOrNull { it.id == signing }?.label
                    ?: "Debug key",
                color = c.mock.muted,
                fontSize = 13.sp,
                fontFamily = Sans,
            )
            Text(
                "Passwords and private keys stay in app-private storage.",
                color = c.mock.muted,
                fontSize = 12.sp,
                fontFamily = Sans,
            )
        }
    }
}

/** What the Gradle page read in one go. */
private data class GradleSnapshot(
    val ready: Boolean,
    val sdkReady: Boolean,
    val bytes: Long,
    val packages: List<String>,
)

/** What the Native tools page read in one go. */
private data class NativeSnapshot(
    val ready: Boolean,
    val ndkReady: Boolean,
    val cmakeReady: Boolean,
    val bytes: Long,
    val gradleReady: Boolean,
)

@Composable
internal fun SdkManagerPage(
    onBack: () -> Unit,
    onShowLicences: () -> Unit = {},
) {
    val context = LocalContext.current
    val store = remember(context) {
        PlatformStore(context, SharedPreferencesKeyValueStore(context))
    }
    val scope = rememberCoroutineScope()
    var license by remember { mutableStateOf(store.licenseAccepted()) }
    var licenseFiles by remember { mutableStateOf(store.licensesReady()) }
    var installed by remember { mutableStateOf(store.installedPlatforms().toSet()) }
    var defaultPlatform by remember { mutableStateOf(store.defaultPlatform()) }
    var defaultBuildTools by remember { mutableStateOf(store.defaultBuildTools()) }
    var picker by remember { mutableStateOf(TcSdkPicker.None) }
    var download by remember { mutableStateOf<TcSdkDownload>(TcSdkDownload.None) }
    var message by remember { mutableStateOf<String?>(null) }
    var platformTools by remember { mutableStateOf(store.platformToolsReady()) }
    var platformToolsBusy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }

    // The page reads the disk, so the state is taken when the page opens rather than
    // guessed from the last time it was here.
    LaunchedEffect(store) {
        license = store.licenseAccepted()
        licenseFiles = store.licensesReady()
        installed = store.installedPlatforms().toSet()
        defaultPlatform = store.defaultPlatform()
        defaultBuildTools = store.defaultBuildTools()
        platformTools = store.platformToolsReady()
        loaded = true
    }

    /**
     * A download needs the Android SDK licence, and the licence is the user's to accept.
     * The old page asked at the moment of the install; the new design lets the user choose
     * first, so the choice is refused with a line that says what to do.
     */
    fun licenceAccepted(): Boolean = license

    /**
     * A download cannot ask halfway through, so the licence is accepted for the user before
     * it starts. The acceptance is permanent; there is no path that takes it back.
     */
    fun ensureLicence(): Boolean {
        if (!license || !licenseFiles) {
            store.acceptLicense()
            license = store.licenseAccepted()
            licenseFiles = store.licensesReady()
        }
        return license && licenseFiles
    }

    /** Downloads a platform and makes it the default, then asks about the old one. */
    fun installPlatform(api: Int) {
        val oldLabel = installed.firstOrNull { it != api }?.let { "Android $it" }
        val oldSize = installed.firstOrNull { it != api }?.let { old ->
            SdkPlatforms.firstOrNull { it.api == old }?.sizeBytes?.let { bytes ->
                (bytes / 1_000_000).toInt()
            }
        }
        download = TcSdkDownload.Running("Android $api", 0, 0)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.installPlatform(api) { done, total ->
                    scope.launch {
                        val mb = if (total > 0) (done * 100 / total).toInt() else 0
                        download = TcSdkDownload.Running(
                            "Android $api",
                            mb,
                            SdkPlatforms.firstOrNull { it.api == api }
                                ?.let { (it.sizeBytes / (1024 * 1024)).toInt() } ?: 0,
                        )
                    }
                }
            }
            installed = store.installedPlatforms().toSet()
            val failure = result.exceptionOrNull()
            if (failure != null) {
                message = failure.message ?: "The download did not finish."
                download = TcSdkDownload.None
            } else {
                store.setDefaultPlatform(api)
                defaultPlatform = api
                message = null
                download = TcSdkDownload.Finished("Android $api", oldLabel, oldSize)
            }
        }
    }

    /** The same for the build tools. */
    fun installBuildTools(version: String) {
        val oldLabel = defaultBuildTools.takeIf { it != version }
        download = TcSdkDownload.Running("Build tools $version", 0, 0)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.installBuildTools { done, total ->
                    scope.launch {
                        val mb = if (total > 0) (done * 100 / total).toInt() else 0
                        download = TcSdkDownload.Running("Build tools $version", mb, 15)
                    }
                }
            }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                message = failure.message ?: "The download did not finish."
                download = TcSdkDownload.None
            } else {
                store.setDefaultBuildTools(version)
                defaultBuildTools = version
                message = null
                download = TcSdkDownload.Finished("Build tools $version", oldLabel, null)
            }
        }
    }

    val platforms = SdkPlatforms.map { platform ->
        TcSdkChoice(
            id = "android-${platform.api}",
            label = "Android ${platform.api}",
            installed = platform.api in installed,
            sizeMb = (platform.sizeBytes / 1_000_000).toInt(),
            isDefault = platform.api == defaultPlatform && platform.api in installed,
        )
    }
    val buildTools = listOf(defaultBuildTools, PlatformStore.BUILD_TOOLS_VERSION)
        .distinct()
        .map { version ->
            TcSdkChoice(
                id = version,
                label = version,
                // A folder whose binaries are for another processor is not an install.
                installed = store.buildToolsDir(version)
                    ?.let { store.buildToolsUsable(it) } == true,
                sizeMb = (PlatformStore.BUILD_TOOLS_SIZE / 1_000_000).toInt(),
                isDefault = version == defaultBuildTools,
            )
        }
    // Only what is really on the phone, and only when it is not the one in use.
    val unused = installed.filter { it != defaultPlatform }
    val unusedSummary = unused.firstOrNull()?.let { api ->
        val size = SdkPlatforms.firstOrNull { it.api == api }?.sizeBytes
        "Android $api" + (size?.let { " · frees ${it / 1_000_000} MB" } ?: "")
    }

    SdkManagerScreen(
        state = TcSdkManagerState(
            platforms = platforms,
            buildTools = buildTools,
            licencesAccepted = licenseFiles,
            platformToolsInstalled = platformTools,
            unusedSummary = unusedSummary,
            picker = picker,
            download = download,
            loaded = loaded,
            platformToolsBusy = platformToolsBusy,
            message = message,
        ),
        onBack = onBack,
        onOpenPicker = { picker = it },
        onClosePicker = { picker = TcSdkPicker.None },
        onChoose = { which, choice ->
            when (which) {
                TcSdkPicker.Platform -> {
                    val api = choice.id.removePrefix("android-").toIntOrNull()
                    if (api == null) return@SdkManagerScreen
                    if (choice.installed) {
                        // Already on the phone: it just becomes the default.
                        store.setDefaultPlatform(api)
                        defaultPlatform = api
                        picker = TcSdkPicker.None
                    } else if (!ensureLicence()) {
                        message = "The SDK licence could not be written. Try again."
                    } else {
                        installPlatform(api)
                    }
                }
                TcSdkPicker.BuildTools -> {
                    if (choice.installed) {
                        store.setDefaultBuildTools(choice.id)
                        defaultBuildTools = choice.id
                        picker = TcSdkPicker.None
                    } else if (!ensureLicence()) {
                        message = "The SDK licence could not be written. Try again."
                    } else {
                        installBuildTools(choice.id)
                    }
                }
                TcSdkPicker.None -> Unit
            }
        },
        onCancelDownload = { download = TcSdkDownload.None },
        onRemoveOld = {
            // The existing delete code.
            val old = installed.firstOrNull { it != defaultPlatform }
            if (old != null) {
                store.removePlatform(old)
                installed = store.installedPlatforms().toSet()
            }
            download = TcSdkDownload.None
        },
        onKeepOld = { download = TcSdkDownload.None },
        onRemoveUnused = {
            // The existing delete code for a platform that is not in use.
            unused.forEach { store.removePlatform(it) }
            installed = store.installedPlatforms().toSet()
        },
        onPlatformTools = {
            // Tapping the row only installs; deleting a package is never one tap away.
            if (!platformTools && !platformToolsBusy) {
                platformToolsBusy = true
                scope.launch {
                    ensureLicence()
                    val result = withContext(Dispatchers.IO) {
                        store.installPlatformTools { _, _ -> }
                    }
                    platformTools = store.platformToolsReady()
                    platformToolsBusy = false
                    message = result.exceptionOrNull()?.message
                }
            }
        },
        onLicences = {
            if (licenseFiles) {
                // The acceptance is permanent: tapping the row shows the licence text, it
                // never takes the acceptance back.
                onShowLicences()
            } else {
                store.acceptLicense()
                license = store.licenseAccepted()
                licenseFiles = store.licensesReady()
                message = null
            }
        },
    )
}

@Composable
internal fun SigningKeysPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val store = remember(context) { SigningStore(context) }
    var keys by remember { mutableStateOf(store.allKeys()) }
    var selected by remember { mutableStateOf(store.selectedId()) }
    var message by remember { mutableStateOf<String?>(null) }
    var importBytes by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }
    var alias by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmGenerate by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes != null) {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "keystore"
                importBytes = bytes to name
                alias = name.substringBeforeLast('.')
            } else {
                message = "That file could not be read."
            }
        }
    }

    fun refresh() {
        keys = store.allKeys()
        selected = store.selectedId()
    }

    SettingsPageScaffold(title = "Signing keys", onBack = onBack) {
        keys.forEach { key ->
            PageCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            key.label,
                            color = c.mock.text,
                            fontSize = 14.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            when (key.source) {
                                SigningKeySource.Debug -> "Debug · generated on this phone"
                                SigningKeySource.Generated -> "Release · device-bound"
                                SigningKeySource.Imported -> "Imported · exportable"
                            },
                            color = c.mock.muted,
                            fontSize = 12.sp,
                            fontFamily = Sans,
                        )
                        Text(
                            key.subject,
                            color = c.mock.muted,
                            fontSize = 11.sp,
                            fontFamily = Mono,
                            maxLines = 2,
                        )
                    }
                    Text(
                        if (key.id == selected) "Selected" else "Use",
                        color = if (key.id == selected) c.mock.accent else c.mock.muted,
                        fontSize = 12.sp,
                        fontFamily = Sans,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                store.select(key.id)
                                refresh()
                                message = "${key.label} selected."
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
                when (key.source) {
                    SigningKeySource.Debug -> PageAction("Reset debug key") {
                        store.resetDebug().onFailure { message = it.message }
                        refresh()
                    }
                    SigningKeySource.Generated -> PageAction("Delete generated key", danger = true) {
                        store.deleteGenerated()
                        refresh()
                    }
                    SigningKeySource.Imported -> PageAction("Delete", danger = true) {
                        store.deleteImported(key.id)
                        refresh()
                    }
                }
            }
        }
        PageCard {
            Text(
                "Import a release key",
                color = c.mock.text,
                fontSize = 14.sp,
                fontFamily = Sans,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "PKCS#12 or JKS. The password is encrypted with the Android Keystore.",
                color = c.mock.muted,
                fontSize = 12.sp,
                fontFamily = Sans,
            )
            PageAction("Choose keystore file") { picker.launch(arrayOf("*/*")) }
        }
        PageCard {
            Text(
                "Generate a release key",
                color = c.mock.text,
                fontSize = 14.sp,
                fontFamily = Sans,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Generated keys stay on this phone and cannot be exported for Play Store upload.",
                color = c.mock.muted,
                fontSize = 12.sp,
                fontFamily = Sans,
            )
            PageAction("Generate release key") { confirmGenerate = true }
        }
        message?.let { Text(it, color = c.mock.muted, fontSize = 12.sp, fontFamily = Sans) }
    }

    val pending = importBytes
    if (pending != null) {
        CcPopup(
            title = "Import signing key",
            onDismiss = {
                importBytes = null
                password = ""
            },
            actions = {
                CcPopupButton("Cancel", onClick = {
                    importBytes = null
                    password = ""
                })
                CcPopupButton(
                    "Import",
                    PopupButtonStyle.Filled,
                    onClick = {
                        store.importKey(
                            bytes = pending.first,
                            originalName = pending.second,
                            alias = alias,
                            password = password.toCharArray(),
                        ).onSuccess {
                            message = "Imported ${it.label}."
                            refresh()
                        }.onFailure {
                            message = it.message ?: "The key could not be imported."
                        }
                        importBytes = null
                        password = ""
                    },
                )
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(pending.second, color = c.mock.muted, fontSize = 12.sp, fontFamily = Mono)
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Keystore password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (confirmGenerate) {
        CcConfirmPopup(
            title = "Generate release key?",
            message = "This key is generated inside the Android Keystore and cannot be exported. " +
                "Use it to sign APKs installed on this phone, not for a Play Store upload.",
            confirmText = "Generate",
            destructive = false,
            onConfirm = {
                confirmGenerate = false
                store.generateRelease()
                    .onSuccess { message = "Generated ${it.label}." }
                    .onFailure { message = it.message ?: "The key was not generated." }
                refresh()
            },
            onDismiss = { confirmGenerate = false },
        )
    }
}

@Composable
private fun JdkSelectionCard(onChanged: () -> Unit) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val store = remember(context) { JdkStore(context) }
    val scope = rememberCoroutineScope()
    var jdks by remember { mutableStateOf<List<InstalledJdk>>(emptyList()) }
    var selectedPath by remember { mutableStateOf("") }
    var jdk21Ready by remember { mutableStateOf(false) }
    var jdk21Bytes by remember { mutableStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ShellToolsStore.Progress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        val snapshot = withContext(Dispatchers.IO) {
            JdkSnapshot(
                jdks = store.installed(),
                selected = store.selected()?.home?.absolutePath.orEmpty(),
                jdk21Ready = store.jdk21Ready(),
                jdk21Bytes = store.jdk21Bytes(),
            )
        }
        jdks = snapshot.jdks
        selectedPath = snapshot.selected
        jdk21Ready = snapshot.jdk21Ready
        jdk21Bytes = snapshot.jdk21Bytes
    }

    fun choose(jdk: InstalledJdk) {
        if (busy) return
        scope.launch {
            withContext(Dispatchers.IO) { store.select(jdk) }
            refresh()
            onChanged()
        }
    }

    fun install21() {
        if (busy) return
        busy = true
        error = null
        progress = null
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                val result = store.install21 { update -> scope.launch { progress = update } }
                if (result.ok) {
                    val chosen = store.installed().firstOrNull {
                        it.home == store.jdk21Home ||
                            it.home.absolutePath == store.jdk21Home.absolutePath
                    }
                    if (chosen != null && store.selected()?.home == chosen.home) {
                        store.select(chosen)
                    }
                    null
                } else {
                    result.error ?: "JDK 21 did not install."
                }
            }
            busy = false
            progress = null
            refresh()
            if (failure != null) error = failure else onChanged()
        }
    }

    fun remove21() {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val removed = withContext(Dispatchers.IO) { store.remove21() }
            busy = false
            refresh()
            if (!removed) error = "JDK 21 could not be removed." else onChanged()
        }
    }

    LaunchedEffect(store) { refresh() }

    PageCard {
        Text(
            text = "Java for Gradle",
            color = c.mock.text,
            fontSize = 14.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "JDK 17 is the default. JDK 8 and 11 are not offered because AGP 8.x " +
                "requires Java 17 or newer. The selected JDK is written to Gradle and used " +
                "by the editor, closecode build and ./gradlew.",
            color = c.mock.muted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = Sans,
        )
        jdks.forEach { jdk ->
            Text(
                text = "JDK ${jdk.version} · ${jdk.home.absolutePath}",
                color = c.mock.text,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = Sans,
            )
            Text(
                text = when {
                    !jdk.supported -> "${jdk.source} · unsupported by AGP 8.x"
                    jdk.home.absolutePath == selectedPath -> "${jdk.source} · selected"
                    else -> jdk.source
                },
                color = if (jdk.home.absolutePath == selectedPath) c.mock.green else c.mock.muted,
                fontSize = 11.sp,
                fontFamily = Sans,
            )
            if (jdk.supported && jdk.home.absolutePath != selectedPath) {
                PageAction("Use this JDK") { choose(jdk) }
            }
        }
        if (jdk21Ready) {
            Text(
                text = "JDK 21 · ${store.jdk21Home.absolutePath}",
                color = c.mock.text,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = Sans,
            )
            Text(
                text = "${humanSize(jdk21Bytes)} on this phone",
                color = c.mock.muted,
                fontSize = 11.sp,
                fontFamily = Sans,
            )
            PageAction("Remove JDK 21", danger = true) { remove21() }
        } else {
            Text(
                text = "JDK 21 is optional. It downloads the current verified Termux OpenJDK 21 " +
                    "package; JDK 17 stays installed.",
                color = c.mock.muted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = Sans,
            )
            PageAction("Install JDK 21") { install21() }
        }
        if (busy) {
            val current = progress
            Text(
                text = current?.message ?: "Preparing JDK 21…",
                color = c.mock.muted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = Sans,
            )
            if (current != null && current.totalBytes > 0) {
                Text(
                    text = "${humanSize(current.doneBytes)} of ${humanSize(current.totalBytes)}",
                    color = c.mock.muted,
                    fontSize = 11.sp,
                    fontFamily = Sans,
                )
            }
        }
        error?.let { message ->
            Text(
                text = message,
                color = c.mock.danger,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = Sans,
            )
        }
    }
}

private data class JdkSnapshot(
    val jdks: List<InstalledJdk>,
    val selected: String,
    val jdk21Ready: Boolean,
    val jdk21Bytes: Long,
)

@Composable
internal fun GradleToolsPage(
    onBack: () -> Unit,
    onOpenSdk: () -> Unit,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val store = remember(context) {
        GradleToolsStore(context, GradleToolsManifest.load(context))
    }
    val platform = remember(context) {
        PlatformStore(context, SharedPreferencesKeyValueStore(context))
    }
    val jdks = remember(context) { JdkStore(context) }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var sdkReady by remember { mutableStateOf(false) }
    var bytes by remember { mutableStateOf(0L) }
    var packages by remember { mutableStateOf(emptyList<String>()) }
    var installing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ShellToolsStore.Progress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    var showPackages by remember { mutableStateOf(false) }
    var installedJdks by remember { mutableStateOf<List<InstalledJdk>>(emptyList()) }
    var selectedJdk by remember { mutableStateOf("") }

    suspend fun refresh() {
        // Every read is guarded: one unreadable folder must not leave the page stuck on
        // "Checking…" forever. loaded flips in finally so the screen always leaves that state.
        try {
            val snapshot = withContext(Dispatchers.IO) {
                runCatching {
                    GradleSnapshot(
                        ready = store.isReady(),
                        sdkReady = platform.androidJar(ProjectPins.COMPILE_SDK)?.isFile == true &&
                            platform.buildToolsDir() != null,
                        bytes = store.installedBytes(),
                        packages = store.installedPackages(),
                    )
                }.getOrElse {
                    GradleSnapshot(false, false, 0L, emptyList())
                }
            }
            ready = snapshot.ready
            sdkReady = snapshot.sdkReady
            bytes = snapshot.bytes
            packages = snapshot.packages
            installedJdks = withContext(Dispatchers.IO) {
                runCatching { jdks.installed() }.getOrElse { emptyList() }
            }
            selectedJdk = withContext(Dispatchers.IO) {
                runCatching { jdks.selected()?.home?.absolutePath.orEmpty() }
                    .getOrElse { "" }
            }
        } finally {
            loaded = true
        }
    }

    fun install() {
        if (installing) return
        installing = true
        error = null
        progress = null
        fun report(stage: String, component: String, done: Long, total: Long, message: String) {
            scope.launch {
                progress = ShellToolsStore.Progress(stage, done, total, component, message)
            }
        }
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                try {
                    platform.acceptLicense()
                    report("download", "Android ${ProjectPins.COMPILE_SDK}", 0L, 0L,
                        "Downloading Android ${ProjectPins.COMPILE_SDK}…")
                    platform.installPlatform(ProjectPins.COMPILE_SDK) { done, total ->
                        report("download", "Android ${ProjectPins.COMPILE_SDK}", done, total,
                            "Downloading Android ${ProjectPins.COMPILE_SDK}…")
                    }.getOrThrow()
                    report("download", "Build tools ${platform.buildToolsVersion()}", 0L, 0L,
                        "Downloading build tools…")
                    platform.installBuildTools { done, total ->
                        report("download", "Build tools ${platform.buildToolsVersion()}", done, total,
                            "Downloading build tools…")
                    }.getOrThrow()
                    val result = store.install(progress = { update ->
                        report(update.stage, update.packageName ?: "JDK and Gradle",
                            update.doneBytes, update.totalBytes, update.message)
                    })
                    if (!result.ok) {
                        IllegalStateException(result.error ?: "The Gradle tools did not install.")
                    } else {
                        null
                    }
                } catch (error: Throwable) {
                    error
                }
            }
            installing = false
            progress = null
            refresh()
            if (failure != null) {
                error = failure.message ?: failure.javaClass.simpleName
            } else {
                onChanged()
            }
        }
    }

    fun remove() {
        if (removing) return
        removing = true
        error = null
        scope.launch {
            val removed = withContext(Dispatchers.IO) { store.remove() }
            removing = false
            refresh()
            if (!removed) error = "The Gradle tools could not be removed." else onChanged()
        }
    }

    LaunchedEffect(store) { refresh() }

    val jdkChoices = installedJdks.map { jdk ->
        TcJdkChoice(
            id = jdk.home.absolutePath,
            label = "JDK ${jdk.version}",
            detail = if (jdk.home.absolutePath == selectedJdk) "Selected" else "Tap to use",
            selected = jdk.home.absolutePath == selectedJdk,
        )
    }
    val selectedVersion = installedJdks.firstOrNull { it.home.absolutePath == selectedJdk }?.version
        ?.substringBefore(' ')
        ?: "JDK 17"

    FullGradleScreen(
        state = TcFullGradleState(
            installed = ready,
            loaded = loaded,
            details = listOf(
                "Gradle" to store.manifest.distribution.version,
                "Java" to (selectedVersion),
                "Size on phone" to humanBytes(bytes),
                "Android SDK" to if (sdkReady) "Ready" else "Not installed",
            ),
            jdks = jdkChoices,
            // The app does not really count the libraries, so no number is shown.
            packageCount = null,
            progressText = progress?.message
                ?: if (installing) "Preparing the download…" else null,
            errorText = error,
            jdkToInstall = if (!jdks.jdk21Ready()) {
                TcJdkChoice(
                    id = "jdk-21",
                    label = "JDK 21",
                    detail = "Tap to install it",
                    selected = false,
                )
            } else {
                null
            },
            sdkMissing = ready && !sdkReady,
        ),
        onBack = onBack,
        onInstall = { install() },
        onSelectJdk = { choice ->
            val jdk = installedJdks.firstOrNull { it.home.absolutePath == choice.id } ?: return@FullGradleScreen
            scope.launch {
                withContext(Dispatchers.IO) { jdks.select(jdk) }
                refresh()
                onChanged()
            }
        },
        onOpenPackages = { showPackages = true },
        onRemove = { confirmRemove = true },
        onInstallJdk = { choice ->
            // The same installer the Settings screen and the CLI use.
            scope.launch {
                val failure = withContext(Dispatchers.IO) {
                    val result = jdks.install21 { update ->
                        scope.launch { progress = update }
                    }
                    if (result.ok) null else (result.error ?: "JDK 21 did not install.")
                }
                refresh()
                if (failure != null) error = failure else onChanged()
            }
        },
        onOpenSdk = onOpenSdk,
    )

    if (showPackages) {
        TcSheet(onDismiss = { showPackages = false }) {
            TcSheetTitle("Installed packages", "What the Gradle tools brought with them")
            if (packages.isEmpty()) {
                Text(
                    "Nothing is listed.",
                    color = c.mock.muted,
                    fontSize = 12.5.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                )
            } else {
                packages.forEach { name ->
                    Text(
                        text = name,
                        color = c.mock.text,
                        fontSize = 12.5.sp,
                        fontFamily = Mono,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }

    if (confirmRemove) {
        TcSheet(onDismiss = { confirmRemove = false }) {
            TcSheetTitle(
                "Remove the Gradle tools?",
                "JDK and Gradle are deleted. Your projects are not touched.",
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TcButton("Cancel", { confirmRemove = false }, Modifier.weight(1f))
                TcButton("Remove", {
                    confirmRemove = false
                    remove()
                }, Modifier.weight(1f), danger = true)
            }
        }
    }
}

@Composable
internal fun NativeToolsPage(
    onBack: () -> Unit,
    onOpenGradle: () -> Unit,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val store = remember(context) { NativeToolsStore(context) }
    val gradle = remember(context) { GradleToolsStore(context, GradleToolsManifest.load(context)) }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(NativeSnapshot(false, false, false, 0L, false)) }
    var installing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ShellToolsStore.Progress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    suspend fun refresh() {
        snapshot = withContext(Dispatchers.IO) {
            NativeSnapshot(
                ready = store.isReady(),
                ndkReady = store.ndkReady(),
                cmakeReady = store.cmakeReady(),
                bytes = store.installedBytes(),
                gradleReady = gradle.isReady(),
            )
        }
        loaded = true
    }

    fun install() {
        if (installing) return
        installing = true
        error = null
        progress = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.install { update -> scope.launch { progress = update } }
            }
            installing = false
            progress = null
            refresh()
            if (!result.ok) {
                error = result.error ?: "The native tools did not install."
            } else {
                onChanged()
            }
        }
    }

    fun remove() {
        if (removing) return
        removing = true
        error = null
        scope.launch {
            val removed = withContext(Dispatchers.IO) { store.remove() }
            removing = false
            refresh()
            if (!removed) error = "The native tools could not be removed."
            onChanged()
        }
    }

    LaunchedEffect(store) { refresh() }

    ToolchainScaffold(
        title = "Native tools",
        onBack = onBack,
        subtitle = if (snapshot.ready) humanSize(snapshot.bytes) else null,
        menu = { TcOverflowButton { menuOpen = true } },
    ) {
        // The explanation belongs with the page, not in a card of its own.
        item {
            TcHelpText(
                "Projects with C/C++ sources need the Android NDK and CMake. They are " +
                    "optional: projects without native code do not need them, and native " +
                    "projects build with Full Gradle, which is picked automatically once it " +
                    "is installed. Google ships desktop NDK binaries, so these come from " +
                    "AndroidIDE-NDK instead of the SDK Manager.",
            )
        }

        when {
            !loaded -> item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CcIcon("check", c.mock.muted, 20.dp)
                        Text(
                            text = "Checking native tools…",
                            color = c.mock.muted,
                            fontSize = 13.sp,
                            fontFamily = Sans,
                        )
                    }
                }
            }

            installing -> item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                    ) {
                        val current = progress
                        Text(
                            text = current?.message ?: "Preparing the download…",
                            color = c.mock.text,
                            fontSize = 13.sp,
                            fontFamily = Sans,
                        )
                        val fraction = if (current != null && current.totalBytes > 0) {
                            (current.doneBytes.toFloat() / current.totalBytes).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(c.mock.grayBg),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(fraction)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(c.mock.accent),
                            )
                        }
                        if (current != null && current.totalBytes > 0) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "${humanSize(current.doneBytes)} of " +
                                    humanSize(current.totalBytes),
                                color = c.mock.muted,
                                fontSize = 12.sp,
                                fontFamily = Sans,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Keep CloseCode open. The NDK alone is about 540 MB to " +
                                "download and more once unpacked.",
                            color = c.mock.muted,
                            fontSize = 11.sp,
                            fontFamily = Sans,
                        )
                    }
                }
            }

            removing -> item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Text(
                        text = "Removing native tools…",
                        color = c.mock.muted,
                        fontSize = 13.sp,
                        fontFamily = Sans,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    )
                }
            }

            snapshot.ready -> {
                item {
                    Spacer(Modifier.height(8.dp))
                    TcGroupCard {
                        TcToolRow(
                            icon = "layers",
                            tile = TcTile.Green,
                            title = "NDK",
                            subtitle = "NDK ${store.manifest.ndk.version} · on this phone",
                        ) {
                            TcStatusChip("Installed")
                        }
                        TcToolRow(
                            icon = "cog",
                            tile = TcTile.Green,
                            title = "CMake",
                            subtitle = "CMake ${store.manifest.cmake.version} · on this phone",
                            showDivider = false,
                        ) {
                            TcStatusChip("Installed")
                        }
                    }
                }
                if (!snapshot.gradleReady) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        TcHelpText(
                            "Full Gradle is not installed. Native projects need it before " +
                                "they can build.",
                        )
                        Text(
                            text = "Open Full Gradle",
                            color = c.mock.accent,
                            fontSize = 12.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable(onClick = onOpenGradle)
                                .padding(horizontal = 22.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            else -> {
                item {
                    Spacer(Modifier.height(8.dp))
                    TcGroupCard {
                        TcToolRow(
                            icon = "layers",
                            tile = if (snapshot.ndkReady) TcTile.Green else TcTile.Gray,
                            title = "NDK",
                            subtitle = if (snapshot.ndkReady) {
                                "NDK ${store.manifest.ndk.version} · on this phone"
                            } else {
                                "NDK ${store.manifest.ndk.version} · not installed"
                            },
                        ) {
                            if (snapshot.ndkReady) {
                                TcStatusChip("Installed")
                            } else {
                                TcStatusChip("Missing", TcChipKind.Off)
                            }
                        }
                        TcToolRow(
                            icon = "cog",
                            tile = if (snapshot.cmakeReady) TcTile.Green else TcTile.Gray,
                            title = "CMake",
                            subtitle = if (snapshot.cmakeReady) {
                                "CMake ${store.manifest.cmake.version} · on this phone"
                            } else {
                                "CMake ${store.manifest.cmake.version} · not installed"
                            },
                            showDivider = false,
                        ) {
                            if (snapshot.cmakeReady) {
                                TcStatusChip("Installed")
                            } else {
                                TcStatusChip("Missing", TcChipKind.Off)
                            }
                        }
                    }
                }
                if (!snapshot.gradleReady) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        TcHelpText(
                            "Full Gradle is not installed. Native projects need it before " +
                                "they can build.",
                        )
                        Text(
                            text = "Open Full Gradle",
                            color = c.mock.accent,
                            fontSize = 12.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable(onClick = onOpenGradle)
                                .padding(horizontal = 22.dp, vertical = 4.dp),
                        )
                    }
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    TcHelpText(
                        "The NDK download is about 540 MB and the installed tools take well " +
                            "over 1 GB. A Wi-Fi connection and free storage are recommended. " +
                            "The tools land in the CloseCode SDK folder, where Full Gradle " +
                            "looks for them.",
                    )
                }
                item {
                    Spacer(Modifier.height(14.dp))
                    TcButton(
                        text = if (!snapshot.ndkReady && !snapshot.cmakeReady) {
                            "Download NDK and CMake"
                        } else {
                            "Finish native tools install"
                        },
                        onClick = { install() },
                        primary = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp),
                    )
                }
            }
        }

        error?.let { message ->
            item {
                Spacer(Modifier.height(14.dp))
                TcGroupCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Text(
                            text = message,
                            color = c.mock.danger,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = Sans,
                        )
                        if (!installing) {
                            Spacer(Modifier.height(10.dp))
                            TcButton("Try again", { install() })
                        }
                    }
                }
            }
        }
    }

    if (menuOpen) {
        TcSheet(onDismiss = { menuOpen = false }) {
            TcSheetTitle(title = "Native tools", subtitle = "NDK and CMake on this phone")
            TcMenuSheet(
                title = "Actions",
                actions = listOf(
                    TcMenuAction(
                        label = "Remove native tools",
                        subtitle = "Deletes the downloaded NDK and CMake",
                        danger = true,
                        onClick = { confirmRemove = true },
                    ),
                ),
                onDismiss = { menuOpen = false },
            )
        }
    }

    if (confirmRemove) {
        CcPopup(
            title = "Remove native tools?",
            subtitle = "The downloaded NDK and CMake are deleted. Projects and project " +
                "files are not touched. Native projects stop building until you reinstall.",
            onDismiss = { confirmRemove = false },
            actions = {
                CcPopupButton("Cancel", onClick = { confirmRemove = false })
                CcPopupButton(
                    "Remove everything",
                    style = PopupButtonStyle.Danger,
                ) {
                    confirmRemove = false
                    remove()
                }
            },
        ) {}
    }
}


@Composable
private fun ShellToolsMenu(
    onDismiss: () -> Unit,
    onRemove: () -> Unit,
) {
    TcSheet(onDismiss = onDismiss) {
        TcSheetTitle(title = "Shell tools", subtitle = "Termux command pack on this phone")
        TcMenuSheet(
            title = "Actions",
            actions = listOf(
                TcMenuAction(
                    label = "Remove shell tools",
                    subtitle = "Deletes the downloaded command pack",
                    danger = true,
                    onClick = onRemove,
                ),
            ),
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun OptionalPacksPage(
    onBack: () -> Unit,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val store = remember(context) {
        OptionalPacks.store(context, OptionalPacks.bundle)
    }
    val manifest = remember(context) {
        ShellToolsManifest.load(context, OptionalPacks.bundle.asset)
    }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var bytes by remember { mutableStateOf(0L) }
    var packages by remember { mutableStateOf(emptyList<String>()) }
    var installing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ShellToolsStore.Progress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val snapshot = withContext(Dispatchers.IO) {
            Triple(store.isReady(), store.installedBytes(), store.installedPackages())
        }
        ready = snapshot.first
        bytes = snapshot.second
        packages = snapshot.third
        loaded = true
    }

    fun install() {
        if (installing) return
        installing = true
        error = null
        progress = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.install { update -> scope.launch { progress = update } }
            }
            installing = false
            progress = null
            refresh()
            if (!result.ok) error = result.error ?: "The optional tools did not install."
            else onChanged()
        }
    }

    fun remove() {
        if (removing) return
        removing = true
        error = null
        scope.launch {
            val removed = withContext(Dispatchers.IO) { store.remove() }
            removing = false
            refresh()
            if (!removed) error = "The optional tools could not be removed."
            else onChanged()
        }
    }

    LaunchedEffect(store) { refresh() }

    ToolchainScaffold(
        title = "Optional packs",
        onBack = onBack,
        menu = { TcOverflowButton { menuOpen = true } },
    ) {
        item {
            TcHelpText(
                "ffmpeg, sqlite3, ImageMagick and the language packs download together as " +
                    "one bundle. It installs into CloseCode and can be removed any time.",
            )
        }

        when {
            !loaded -> item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Text(
                        text = "Checking optional tools…",
                        color = c.mock.muted,
                        fontSize = 13.sp,
                        fontFamily = Sans,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    )
                }
            }

            installing -> item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                        val current = progress
                        Text(
                            text = current?.message ?: "Preparing the download…",
                            color = c.mock.text,
                            fontSize = 13.sp,
                            fontFamily = Sans,
                        )
                        val fraction = if (current != null && current.totalBytes > 0) {
                            (current.doneBytes.toFloat() / current.totalBytes).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(c.mock.grayBg),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(fraction)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(c.mock.accent),
                            )
                        }
                        if (current != null && current.totalBytes > 0) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "${humanSize(current.doneBytes)} of " +
                                    humanSize(current.totalBytes),
                                color = c.mock.muted,
                                fontSize = 12.sp,
                                fontFamily = Sans,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Keep CloseCode open while the packages download.",
                            color = c.mock.muted,
                            fontSize = 11.sp,
                            fontFamily = Sans,
                        )
                    }
                }
            }

            removing -> item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Text(
                        text = "Removing optional tools…",
                        color = c.mock.muted,
                        fontSize = 13.sp,
                        fontFamily = Sans,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    )
                }
            }

            ready -> {
                item {
                    Spacer(Modifier.height(8.dp))
                    TcGroupCard {
                        TcToolRow(
                            icon = "preview",
                            tile = TcTile.Green,
                            title = "Optional tools",
                            subtitle = "Installed · ${humanSize(bytes)} on this phone",
                            showDivider = false,
                        ) {
                            TcStatusChip("Installed")
                        }
                    }
                }
                item {
                    TcHelpText(
                        if (packages.isEmpty()) {
                            "New terminal tabs and OpenCode shells use these commands."
                        } else {
                            "Includes ${packages.size} packages. New terminal tabs and " +
                                "OpenCode shells use them; reopen an existing shell to pick " +
                                "them up."
                        },
                    )
                }
            }

            else -> {
                item {
                    Spacer(Modifier.height(8.dp))
                    TcGroupCard {
                        TcToolRow(
                            icon = "preview",
                            tile = TcTile.Purple,
                            title = "Optional tools",
                            subtitle = "Not installed · ${manifest.roots.size} packages",
                            showDivider = false,
                        ) {
                            TcPillButton("Install", primary = true) { install() }
                        }
                    }
                }
                item {
                    TcHelpText(
                        "Download size depends on the current Termux packages. A Wi-Fi " +
                            "connection is recommended.",
                    )
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    TcButton(
                        text = "Download optional tools",
                        onClick = { install() },
                        primary = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp),
                    )
                }
            }
        }

        error?.let { message ->
            item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Text(
                            text = message,
                            color = c.mock.danger,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = Sans,
                        )
                        if (!installing) {
                            Spacer(Modifier.height(10.dp))
                            TcButton("Try again", { install() })
                        }
                    }
                }
            }
        }
    }

    if (menuOpen) {
        TcSheet(onDismiss = { menuOpen = false }) {
            TcSheetTitle(title = "Optional tools", subtitle = "Media and language tools")
            TcMenuSheet(
                title = "Actions",
                actions = listOf(
                    TcMenuAction(
                        label = "Remove optional tools",
                        subtitle = "Deletes the downloaded bundle",
                        danger = true,
                        onClick = { confirmRemove = true },
                    ),
                ),
                onDismiss = { menuOpen = false },
            )
        }
    }

    if (confirmRemove) {
        CcPopup(
            title = "Remove optional tools?",
            subtitle = "The downloaded bundle is deleted. Projects and project files are " +
                "not touched.",
            onDismiss = { confirmRemove = false },
            actions = {
                CcPopupButton("Cancel", onClick = { confirmRemove = false })
                CcPopupButton(
                    "Remove",
                    style = PopupButtonStyle.Danger,
                ) {
                    confirmRemove = false
                    remove()
                }
            },
        ) {}
    }
}

@Composable
internal fun ShellToolsPage(
    onBack: () -> Unit,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val c = LocalPageColors.current
    val store = remember(context) {
        ShellToolsStore(context, ShellToolsManifest.load(context))
    }
    val manifest = remember(context) { ShellToolsManifest.load(context) }
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var bytes by remember { mutableStateOf(0L) }
    var packages by remember { mutableStateOf(emptyList<String>()) }
    var installing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var pythonNeedsRepair by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ShellToolsStore.Progress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var packagesOpen by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val snapshot = withContext(Dispatchers.IO) {
            Triple(store.isReady(), store.installedBytes(), store.installedPackages())
        }
        ready = snapshot.first
        bytes = snapshot.second
        packages = snapshot.third
        pythonNeedsRepair = withContext(Dispatchers.IO) {
            PythonPackRepair.needsRepair(store.directory)
        }
        loaded = true
    }

    fun install() {
        if (installing) return
        installing = true
        error = null
        progress = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.install { update ->
                    scope.launch { progress = update }
                }
            }
            installing = false
            progress = null
            refresh()
            if (!result.ok) {
                error = result.error ?: "The shell tools did not install."
            } else {
                onChanged()
            }
        }
    }

    fun remove() {
        if (removing) return
        removing = true
        error = null
        scope.launch {
            val removed = withContext(Dispatchers.IO) { store.remove() }
            removing = false
            refresh()
            if (!removed) error = "The shell tools could not be removed."
            onChanged()
        }
    }

    fun repairPython() {
        if (installing || removing) return
        installing = true
        error = null
        progress = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                store.repairPython { update -> scope.launch { progress = update } }
            }
            installing = false
            progress = null
            refresh()
            if (!result.ok) {
                error = result.error ?: "Python could not be repaired."
            } else {
                onChanged()
            }
        }
    }

    LaunchedEffect(store) { refresh() }

    SettingsPageScaffold(
        title = "Shell tools",
        onBack = onBack,
        menu = { TcOverflowButton { menuOpen = true } },
    ) {
        Text(
            text = "Android's shell is real, but it only includes Android's own commands. " +
                "This optional pack adds the Termux builds of git, curl, Python, Node, zip " +
                "and jq under CloseCode's private storage. It does not need root.",
            color = c.mock.muted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = Sans,
        )

        when {
            !loaded -> PageCard {
                Text("Checking shell tools…", color = c.mock.muted, fontSize = 13.sp, fontFamily = Sans)
            }

            installing -> PageCard {
                val current = progress
                Text(
                    text = current?.message ?: "Preparing the download…",
                    color = c.mock.text,
                    fontSize = 13.sp,
                    fontFamily = Sans,
                )
                val fraction = if (current != null && current.totalBytes > 0) {
                    (current.doneBytes.toFloat() / current.totalBytes).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(c.chipBg),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(c.mock.accent),
                    )
                }
                if (current != null && current.totalBytes > 0) {
                    Text(
                        text = "${humanSize(current.doneBytes)} of " +
                            humanSize(current.totalBytes),
                        color = c.mock.muted,
                        fontSize = 12.sp,
                        fontFamily = Sans,
                    )
                }
                Text(
                    text = "Keep CloseCode open while the packages download.",
                    color = c.mock.muted,
                    fontSize = 11.sp,
                    fontFamily = Sans,
                )
            }

            removing -> PageCard {
                Text("Removing shell tools…", color = c.mock.muted, fontSize = 13.sp, fontFamily = Sans)
            }

            ready -> {
                PageCard {
                    Text(
                        text = "Installed",
                        color = c.mock.green,
                        fontSize = 14.sp,
                        fontFamily = Sans,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${humanSize(bytes)} on this phone",
                        color = c.mock.muted,
                        fontSize = 13.sp,
                        fontFamily = Sans,
                    )
                    if (packages.isNotEmpty()) {
                        PageAction(
                            label = if (packagesOpen) {
                                "Hide ${packages.size} installed packages"
                            } else {
                                "Show ${packages.size} installed packages"
                            },
                        ) { packagesOpen = !packagesOpen }
                        if (packagesOpen) {
                            packages.forEach { name ->
                                Text(
                                    text = "· $name",
                                    color = c.mock.muted,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    fontFamily = Sans,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = "New terminal tabs and OpenCode shells use these commands. " +
                            "Close and reopen an existing shell to pick them up.",
                        color = c.mock.muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = Sans,
                    )
                }
                if (pythonNeedsRepair) {
                    PageCard {
                        Text(
                            text = "Python's ensurepip bundle is missing the pip wheel, so " +
                                "python3 -m venv cannot create a working environment. Repair " +
                                "downloads the pinned, verified wheel.",
                            color = c.mock.text,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontFamily = Sans,
                        )
                        PageAction("Repair Python") { repairPython() }
                    }
                }
            }

            else -> PageCard {
                Text(
                    text = "Not installed",
                    color = c.mock.text,
                    fontSize = 14.sp,
                    fontFamily = Sans,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "The download includes: " +
                        manifest.roots.joinToString(", ").ifBlank { "the Termux command pack" } +
                        ".",
                    color = c.mock.muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = Sans,
                )
                Text(
                    text = "Download size depends on the current Termux packages. " +
                        "A Wi-Fi connection is recommended.",
                    color = c.mock.muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = Sans,
                )
                PageAction("Download shell tools") { install() }
            }
        }

        error?.let { message ->
            PageCard {
                Text(
                    text = message,
                    color = c.mock.danger,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontFamily = Sans,
                )
                if (!installing) PageAction("Try again") { install() }
            }
        }

        if (confirmRemove) {
            PageCard {
                Text(
                    text = "Remove the downloaded shell tools? Projects and project files " +
                        "are not touched.",
                    color = c.mock.text,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontFamily = Sans,
                )
                if (removing) {
                    Text("Removing…", color = c.mock.muted, fontSize = 12.sp, fontFamily = Sans)
                } else {
                    PageAction("Remove everything", danger = true) {
                        confirmRemove = false
                        remove()
                    }
                    PageAction("Cancel") { confirmRemove = false }
                }
            }
        }

        PageCard {
            Text(
                text = "This is a Termux package pack, not an Android system install. " +
                    "There is no apt and no root. pip and npm can install packages that " +
                    "do not need extra native libraries; Android-only binaries may not run.",
                color = c.mock.muted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = Sans,
            )
        }
    }

    if (menuOpen) {
        ShellToolsMenu(
            onDismiss = { menuOpen = false },
            onRemove = { confirmRemove = true },
        )
    }
}

private fun humanBytes(bytes: Long): String {
    if (bytes <= 0) return "—"
    val units = listOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) "${bytes} B" else "%.1f %s".format(value, units[unit])
}
