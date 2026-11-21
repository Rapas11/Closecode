package com.closecode.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closecode.ai.OpenCode
import com.closecode.ai.OpenCodeBinary
import com.closecode.ai.OpenCodeDefaults
import com.closecode.ai.OpenCodeRuntime
import com.closecode.build.ToolchainHolder
import com.closecode.debug.BuildInfo
import com.closecode.rememberProjectRepository
import com.closecode.tools.ShellToolsManifest
import com.closecode.tools.ShellToolsStore
import com.closecode.ui.github.GitHubClient
import com.closecode.ui.github.TokenStore
import com.closecode.ui.ide.BackLog
import com.closecode.ui.ide.DefaultTerminalCommands
import com.closecode.ui.ide.GitHubSignIn
import com.closecode.ui.ide.TERMINAL_COMMANDS_KEY
import com.closecode.ui.ide.decodeCommands
import com.closecode.ui.model.TemplateTab
import com.closecode.ui.navigation.rememberScreenStack
import com.closecode.ui.project.ProjectRepository
import com.closecode.ui.theme.LocalCcColors
import com.closecode.ui.theme.Sans
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads the facts the Storage and About rows report, and clears the cache when asked.
 *
 * Every line of it is I/O — a recursive directory walk is the expensive one — so it all sits on
 * [Dispatchers.IO] and the screen renders `…` until an answer comes back.
 */
private class SettingsFacts(
    private val context: Context,
    private val repository: ProjectRepository,
) {
    suspend fun measure(): SettingsLive = withContext(Dispatchers.IO) {
        val buildToolsBytes = dirSize(File(context.filesDir, "toolchain"))
        val shellStore = ShellToolsStore(context, ShellToolsManifest.load(context))
        val shellBytes = if (shellStore.isReady()) shellStore.installedBytes() else 0L
        val arch = OpenCodeRuntime.alpineArch(android.os.Build.SUPPORTED_ABIS.toList())
        val runtimeInstalled = arch != null &&
            OpenCodeRuntime.isInstalled(context, arch) &&
            OpenCodeBinary.isInstalled(context)
        val providerKey = File(OpenCode.home(context), "data/opencode/auth.json")
        SettingsLive(
            projectRoot = runCatching { repository.projectsDir().absolutePath }.getOrDefault("—"),
            projectsSize = humanSize(dirSize(repository.projectsDir())),
            cachesSize = humanSize(dirSize(context.cacheDir) + dirSize(context.codeCacheDir)),
            buildToolsSize = if (buildToolsBytes == 0L) "Not installed" else humanSize(buildToolsBytes),
            shellToolsSize = if (shellBytes == 0L) "Not installed" else humanSize(shellBytes),
            debugFilesSize = humanSize(
                dirSize(File(context.filesDir, "debug")) +
                    dirSize(File(context.filesDir, "crash")),
            ),
            freeSpace = humanSize(android.os.StatFs(context.filesDir.path).availableBytes),
            version = BuildInfo.label,
            toolchainStatus = toolchainStatus(),
            toolchainVersions = toolchainVersions(),
            shellToolsStatus = if (shellStore.isReady()) "Installed" else "Not installed",
            gradleToolsStatus = gradleToolsStatus(),
            nativeToolsStatus = nativeToolsStatus(),
            openCodeRuntimeStatus = if (runtimeInstalled) "Installed" else "Not installed",
            openCodeVersion = OpenCodeDefaults.VERSION,
            providerKeySet = providerKey.isFile && providerKey.length() > 0,
            savedCommandCount = runCatching {
                val kv = SharedPreferencesKeyValueStore(context)
                decodeCommands(kv.getString(TERMINAL_COMMANDS_KEY, null))
                    .ifEmpty { DefaultTerminalCommands }
                    .size
            }.getOrDefault(0),
        )
    }

    private fun gradleToolsStatus(): String {
        val store = com.closecode.tools.GradleToolsStore(
            context,
            com.closecode.tools.GradleToolsManifest.load(context),
        )
        return if (store.isReady()) "Installed" else "Not installed"
    }

    private fun nativeToolsStatus(): String {
        val store = com.closecode.tools.NativeToolsStore(context)
        return if (store.isReady()) "Installed" else "Not installed"
    }

    /** `1.9.24 · 3.46.0 · 8.13.25` — Kotlin, ECJ, R8, from the shipped pack descriptor. */
    private fun toolchainVersions(): String {
        val toolchain = com.closecode.build.ToolchainManifest.load(context)
        return listOf("kotlin-compiler", "ecj", "r8")
            .mapNotNull { id -> toolchain.byId(id)?.version }
            .joinToString(" · ")
    }

    /** Ready only when every pinned file sits at its manifest size. */
    private fun toolchainStatus(): String {
        val toolchain = com.closecode.build.ToolchainManifest.load(context)
        val dir = File(context.filesDir, "toolchain/${toolchain.version}")
        val missing = toolchain.files.count { component ->
            val file = File(dir, component.fileName)
            !(file.isFile && file.length() == component.sizeBytes)
        }
        return if (missing == 0) "Ready" else "$missing files missing"
    }

    /** Only ever touches directories the platform owns; nothing under `filesDir` is touched. */
    suspend fun clearCaches(): SettingsLive {
        withContext(Dispatchers.IO) {
            runCatching { context.cacheDir?.deleteRecursively() }
            runCatching { context.codeCacheDir?.deleteRecursively() }
        }
        return measure()
    }
}

@Composable
fun SettingsScreen(
    activeId: String,
    onActiveChange: (String) -> Unit,
    onBack: () -> Unit,
    settings: Settings,
    onSettingsChange: (Settings) -> Unit,
    onGitHubChanged: () -> Unit = {},
    onOpenSetupGuide: () -> Unit = {},
    templateTab: TemplateTab? = null,
    openDetail: Boolean = false,
    openAgentPermissions: Boolean = false,
    onAgentPermissionsConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val repository = rememberProjectRepository()
    val facts = remember(context, repository) { SettingsFacts(context, repository) }
    val scope = rememberCoroutineScope()
    var live by remember { mutableStateOf(SettingsLive()) }
    var liveLoaded by remember { mutableStateOf(false) }
    var detailOpen by remember { mutableStateOf(openDetail) }
    var refreshKey by remember { mutableStateOf(0) }
    LaunchedEffect(facts, refreshKey) {
        liveLoaded = false
        try {
            live = facts.measure()
        } finally {
            // A scan that throws must still end the "Checking…" state; otherwise every
            // row stays grey for as long as the screen is open.
            liveLoaded = true
        }
    }

    var comingSoon by remember { mutableStateOf<String?>(null) }
    var confirmClearCaches by remember { mutableStateOf(false) }
    var confirmDeleteTools by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var editingString by remember { mutableStateOf<StringSetting?>(null) }
    var updatingRuntime by remember { mutableStateOf(false) }
    val toolchainStore = remember(context) { ToolchainHolder.store(context) }
    val kv = remember(context) { SharedPreferencesKeyValueStore(context) }

    // Every full-screen page is one entry on this stack. Back is a pop, and because the handler
    // below is composed before anything else can leave the route, it can never be skipped.
    val pages = rememberScreenStack<SettingsDestination>()

    val tokenStore = remember(context) { TokenStore(context) }
    var githubToken by remember { mutableStateOf(tokenStore.read()) }
    var githubLogin by remember { mutableStateOf<String?>(null) }
    val gitHubClient = remember { GitHubClient() }
    val authCommand = remember(context) { OpenCode.authCommand(context) }
    LaunchedEffect(githubToken) {
        val token = githubToken
        githubLogin = if (token == null) {
            null
        } else {
            withContext(Dispatchers.IO) { gitHubClient.currentUser(token).getOrNull()?.login }
        }
    }

    // The notification asks for the permissions screen; the page opens once and the flag clears.
    LaunchedEffect(openAgentPermissions) {
        if (openAgentPermissions) {
            if (!pages.contains(SettingsDestination.AgentPermissions)) {
                pages.push(SettingsDestination.AgentPermissions)
            }
            onAgentPermissionsConsumed()
        }
    }

    BackHandler(enabled = pages.isNotEmpty || detailOpen) {
        if (pages.isNotEmpty) {
            val page = pages.pop()
            BackLog.press("settings", "popped $page")
        } else {
            detailOpen = false
            BackLog.press("settings", "closed category")
        }
    }

    val allSections = sections(live, githubLogin, settings, templateTab, loaded = liveLoaded)
    val current = allSections.firstOrNull { it.id == activeId } ?: allSections.first()

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun handleAction(action: SettingsAction) {
        when (action) {
            SettingsAction.CLEAR_CACHES -> confirmClearCaches = true
            SettingsAction.DOWNLOAD_TOOLCHAIN -> pages.push(SettingsDestination.BuildToolsSetup)
            SettingsAction.SETUP_GUIDE -> onOpenSetupGuide()
            SettingsAction.CONNECT_GITHUB -> pages.push(SettingsDestination.GitHubSignIn)
            SettingsAction.DISCONNECT_GITHUB -> confirmSignOut = true
            SettingsAction.SDK_MANAGER -> pages.push(SettingsDestination.SdkManager)
            SettingsAction.SHELL_TOOLS -> pages.push(SettingsDestination.ShellTools)
            SettingsAction.OPTIONAL_PACKS -> pages.push(SettingsDestination.OptionalPacks)
            SettingsAction.FULL_GRADLE -> pages.push(SettingsDestination.GradleTools)
            SettingsAction.NATIVE_TOOLS -> pages.push(SettingsDestination.NativeTools)
            SettingsAction.SIGNING_KEYS -> pages.push(SettingsDestination.SigningKeys)
            SettingsAction.CREDENTIALS -> pages.push(SettingsDestination.Credentials)
            SettingsAction.AGENT_PERMISSIONS -> pages.push(SettingsDestination.AgentPermissions)
            SettingsAction.LICENSES -> pages.push(SettingsDestination.Info("licenses"))
            SettingsAction.PRIVACY -> pages.push(SettingsDestination.Info("privacy"))
            SettingsAction.AI_SETTINGS -> pages.push(SettingsDestination.OpenCodeAi)
            SettingsAction.STORAGE_PROJECTS -> pages.push(SettingsDestination.StorageProjects)
            SettingsAction.BIOMETRIC_LOCK -> comingSoon = "Biometric lock"
            SettingsAction.EDIT_GIT_NAME -> editingString = StringSetting.GIT_NAME
            SettingsAction.EDIT_GIT_EMAIL -> editingString = StringSetting.GIT_EMAIL
            SettingsAction.EDIT_GIT_DEFAULT_BRANCH ->
                editingString = StringSetting.GIT_DEFAULT_BRANCH
            SettingsAction.DELETE_BUILD_TOOLS -> confirmDeleteTools = true
            SettingsAction.SAVED_COMMANDS -> pages.push(SettingsDestination.SavedCommands)
            SettingsAction.SAVED_SIGN_INS -> pages.push(SettingsDestination.SavedSignIns)
            SettingsAction.AI_PROVIDER_KEY -> pages.push(SettingsDestination.ProviderKey)
            SettingsAction.UPDATE_RUNTIME -> {
                if (updatingRuntime) return
                updatingRuntime = true
                scope.launch {
                    val arch = OpenCodeRuntime.alpineArch(android.os.Build.SUPPORTED_ABIS.toList())
                    val ok = runCatching {
                        val resolved = arch ?: error("This phone's CPU has no OpenCode runtime.")
                        withContext(Dispatchers.IO) {
                            OpenCodeRuntime.ensure(context, resolved) {}
                            OpenCodeBinary.ensure(context, android.os.Build.SUPPORTED_ABIS.toList()) {}
                        }
                    }.isSuccess
                    updatingRuntime = false
                    toast(if (ok) "OpenCode runtime updated" else "Could not update OpenCode")
                    refreshKey++
                }
            }
            SettingsAction.SOURCE_CODE -> openUrl(context, "https://github.com/closecode")
            SettingsAction.PROJECT_LOCATION -> pages.push(SettingsDestination.Info("location"))
            SettingsAction.STORAGE_INSPECT_PROJECTS -> pages.push(SettingsDestination.StorageProjects)
            SettingsAction.STORAGE_INSPECT_BUILD_TOOLS -> pages.push(SettingsDestination.GradleTools)
            SettingsAction.STORAGE_INSPECT_SHELL_TOOLS -> pages.push(SettingsDestination.ShellTools)
        }
    }

    val selectedTitle = when (activeId) {
        "general" -> "General"
        "editor" -> "Editor"
        "intelligence" -> "Code Intelligence"
        "build" -> "Build & Toolchain"
        "terminal" -> "Terminal"
        "git" -> "Git & GitHub"
        "appearance" -> "Appearance"
        "storage" -> "Storage"
        "security" -> "Security"
        "about" -> "About"
        else -> null
    }
    // The two popups the Build settings page opens. They are the app's own dialog with the
    // app's own choices, so nothing about them changes.
    var choosingBuildType by remember { mutableStateOf(false) }
    var choosingDownloadNetwork by remember { mutableStateOf(false) }

    /** The platform the SDK Manager made the default, as "Android 35", or nothing. */
    fun platformDefaultApi(): String? {
        val store = com.closecode.build.PlatformStore(
            context,
            com.closecode.ui.settings.SharedPreferencesKeyValueStore(context),
        )
        val api = store.defaultPlatform()
        return if (api in store.installedPlatforms()) "Android $api" else null
    }

    /** The Java version in use, as "JDK 21", or nothing when it is not known. */
    fun selectedJdkLabel(): String? {
        val jdk = com.closecode.tools.JdkStore(context).selected() ?: return null
        return "JDK " + jdk.version.substringBefore(' ')
    }

    val section = allSections.firstOrNull { it.id == activeId }
    val c = LocalCcColors.current
    Box(Modifier.fillMaxSize().background(c.panel)) {
        val page = pages.current
        if (page != null) {
            when (page) {
                SettingsDestination.Developer -> DeveloperPage(onBack = { pages.pop() })
                SettingsDestination.SdkManager -> SdkManagerPage(
                    onBack = { pages.pop() },
                    // The existing licence page; the acceptance itself is never taken back.
                    onShowLicences = { pages.push(SettingsDestination.Info("licenses")) },
                )
                SettingsDestination.SigningKeys -> SigningKeysPage(onBack = { pages.pop() })
                SettingsDestination.Credentials -> CredentialsPage(onBack = { pages.pop() })
                SettingsDestination.AgentPermissions ->
                    AgentPermissionsPage(onBack = { pages.pop() })
                SettingsDestination.OpenCodeAi -> SettingsInfoPage(
                    title = "OpenCode AI",
                    body = "OpenCode runs on this phone for the open project.\n\n" +
                        "This screen only sets up the runtime, the provider key and updates. " +
                        "Chat lives in the OpenCode tool, not in the editor.",
                    onBack = { pages.pop() },
                )
                SettingsDestination.StorageProjects ->
                    StorageProjectsPage(onBack = { pages.pop() })
                SettingsDestination.SavedCommands -> SavedCommandsPage(
                    store = kv,
                    onBack = { pages.pop(); refreshKey++ },
                )
                SettingsDestination.ProviderKey -> ProviderKeyPage(
                    keySet = live.providerKeySet,
                    authCommand = authCommand,
                    onBack = { pages.pop() },
                )
                SettingsDestination.BuildToolsSetup -> ToolchainSetupScreen(
                    store = toolchainStore,
                    onClose = {
                        pages.pop()
                        refreshKey++
                    },
                )
                SettingsDestination.ShellTools -> ShellToolsPage(
                    onBack = { pages.pop(); refreshKey++ },
                    onChanged = { refreshKey++ },
                )
                SettingsDestination.OptionalPacks -> OptionalPacksPage(
                    onBack = { pages.pop(); refreshKey++ },
                    onChanged = { refreshKey++ },
                )
                SettingsDestination.GradleTools -> GradleToolsPage(
                    onBack = { pages.pop(); refreshKey++ },
                    onOpenSdk = { pages.push(SettingsDestination.SdkManager) },
                    onChanged = { refreshKey++ },
                )
                SettingsDestination.NativeTools -> NativeToolsPage(
                    onBack = { pages.pop(); refreshKey++ },
                    onOpenGradle = {
                        pages.pop()
                        pages.push(SettingsDestination.GradleTools)
                    },
                    onChanged = { refreshKey++ },
                )
                SettingsDestination.GitHubSignIn -> GitHubSignIn(
                    onSignedIn = { token ->
                        val stored = tokenStore.write(token)
                        githubToken = token
                        pages.pop()
                        onGitHubChanged()
                        if (!stored) {
                            android.widget.Toast.makeText(
                                context,
                                "Signed in for this session only: this phone cannot store " +
                                    "the token securely.",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    },
                    onDismiss = { pages.pop() },
                )
                SettingsDestination.SavedSignIns -> SavedSignInsPage(
                    login = githubLogin,
                    onBack = { pages.pop() },
                    onSignOut = {
                        tokenStore.clear()
                        githubToken = null
                        onGitHubChanged()
                        pages.pop()
                    },
                )
                is SettingsDestination.Info -> when (page.page) {
                    "privacy" -> SettingsInfoPage("Privacy", PrivacyText) { pages.pop() }
                    "licenses" ->
                        SettingsInfoPage("Open source licenses", LicensesText) { pages.pop() }
                    "location" -> SettingsInfoPage(
                        "Project location",
                        "Projects are stored at:\n\n${live.projectRoot}\n\n" +
                            "Changing the folder is not available in this build.",
                    ) { pages.pop() }
                    else -> SettingsInfoPage(page.page, "") { pages.pop() }
                }
            }
        } else if (!detailOpen) {
            SettingsPanel(
                appName = "CloseCode",
                versionLine = BuildInfo.label,
                selected = selectedTitle,
                onOpen = { cat ->
                    val id = when (cat.title) {
                        "General" -> "general"
                        "Editor" -> "editor"
                        "Code Intelligence" -> "intelligence"
                        "Build & Toolchain" -> "build"
                        "Terminal" -> "terminal"
                        "Git & GitHub" -> "git"
                        "Appearance" -> "appearance"
                        "Storage" -> "storage"
                        "Security" -> "security"
                        "About" -> "about"
                        else -> activeId
                    }
                    onActiveChange(id)
                    detailOpen = true
                },
            )
        } else if (section != null) {
            if (section.id == "build") {
                ToolchainOverviewScreen(
                    state = TcOverviewState(
                        readyToBuild = live.toolchainStatus == "Ready",
                        androidApi = platformDefaultApi(),
                        gradle = if (live.gradleToolsStatus == "Installed") {
                            "Gradle " + com.closecode.tools.GradleToolsManifest
                                .load(context).distribution.version
                        } else {
                            null
                        },
                        jdk = selectedJdkLabel(),
                        androidBuild = listOf(
                            TcToolEntry(
                                "wrench", TcTile.Green,
                                "Build tools", "Compile and package apps",
                                if (live.toolchainStatus == "Ready") {
                                    TcToolStatus.Ready
                                } else {
                                    TcToolStatus.NotInstalled
                                },
                            ) { handleAction(SettingsAction.DOWNLOAD_TOOLCHAIN) },
                            TcToolEntry(
                                "layers", TcTile.Blue,
                                "SDK manager", "Platforms and licences",
                                TcToolStatus.None,
                            ) { handleAction(SettingsAction.SDK_MANAGER) },
                            TcToolEntry(
                                "sliders", TcTile.Orange,
                                "Full Gradle", "JDK and Gradle",
                                if (live.gradleToolsStatus == "Installed") {
                                    TcToolStatus.Installed
                                } else {
                                    TcToolStatus.NotInstalled
                                },
                            ) { handleAction(SettingsAction.FULL_GRADLE) },
                            TcToolEntry(
                                "cog", TcTile.Yellow,
                                "Native tools", "NDK and CMake",
                                if (live.nativeToolsStatus == "Installed") {
                                    TcToolStatus.Installed
                                } else {
                                    TcToolStatus.NotInstalled
                                },
                            ) { handleAction(SettingsAction.NATIVE_TOOLS) },
                        ),
                        terminalAndAi = listOf(
                            TcToolEntry(
                                "term", TcTile.Blue,
                                "Shell tools", "Git, Python, Node, jq",
                                if (live.shellToolsStatus == "Installed") {
                                    TcToolStatus.Installed
                                } else {
                                    TcToolStatus.NotInstalled
                                },
                            ) { handleAction(SettingsAction.SHELL_TOOLS) },
                            TcToolEntry(
                                "bolt", TcTile.Purple,
                                "OpenCode runtime", "Runs the AI agent",
                                if (live.openCodeRuntimeStatus == "Installed") {
                                    TcToolStatus.Installed
                                } else {
                                    TcToolStatus.NotInstalled
                                },
                            ) { handleAction(SettingsAction.AI_SETTINGS) },
                            TcToolEntry(
                                "preview", TcTile.Orange,
                                "Media tools", "ffmpeg, sqlite3",
                                TcToolStatus.None,
                            ) { handleAction(SettingsAction.OPTIONAL_PACKS) },
                            TcToolEntry(
                                "code", TcTile.Purple,
                                "Language packs", "Go, Rust, Dart, PHP, more",
                                TcToolStatus.None,
                            ) { handleAction(SettingsAction.OPTIONAL_PACKS) },
                        ),
                        loading = !liveLoaded,
                    ),
                    onBack = { detailOpen = false },
                )
            } else if (section.id == "build-settings") {
                BuildSettingsScreen(
                    state = TcBuildSettingsState(
                        buildCacheOn = settings.buildCache,
                        buildTypeLabel = settings.buildType,
                        downloadOverLabel = settings.downloadNetwork,
                    ),
                    onBack = { detailOpen = false },
                    onBuildCacheChange = { next ->
                        onSettingsChange(settings.withFlag(BoolSetting.BUILD_CACHE, next))
                    },
                    onPickBuildType = { choosingBuildType = true },
                    onPickDownloadOver = { choosingDownloadNetwork = true },
                    onRemoveTools = { handleAction(SettingsAction.DELETE_BUILD_TOOLS) },
                )
            } else if (section.id == "appearance") {
                AppearanceSettingsPage(
                    settings = settings,
                    onSettingsChange = onSettingsChange,
                    onBack = { detailOpen = false },
                )
            } else {
                SettingsPage(title = section.title, onBack = { detailOpen = false }) {
                    section.groups.forEach { group ->
                        SetGroup(group.title) {
                            group.rows.forEachIndexed { rIdx, row ->
                                SettingsRow(
                                    row = row,
                                    settings = settings,
                                    onSettingsChange = onSettingsChange,
                                    onAction = ::handleAction,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                                if (rIdx != group.rows.lastIndex) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(1.dp)
                                            .background(c.divider)
                                            .padding(start = 62.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (choosingBuildType) {
        SettingsChoiceDialog(
            title = "Default build type",
            choices = BuildTypeChoices,
            selected = settings.buildType,
            onPick = { choice ->
                choosingBuildType = false
                onSettingsChange(settings.withOption(OptionSetting.BUILD_TYPE, choice))
            },
            onDismiss = { choosingBuildType = false },
        )
    }
    if (choosingDownloadNetwork) {
        SettingsChoiceDialog(
            title = "Download over",
            choices = DownloadNetworkChoices,
            selected = settings.downloadNetwork,
            onPick = { choice ->
                choosingDownloadNetwork = false
                onSettingsChange(settings.withOption(OptionSetting.DOWNLOAD_NETWORK, choice))
            },
            onDismiss = { choosingDownloadNetwork = false },
        )
    }

    val editing = editingString
    if (editing != null) {
        val title = when (editing) {
            StringSetting.GIT_NAME -> "Git author name"
            StringSetting.GIT_EMAIL -> "Git author email"
            StringSetting.GIT_DEFAULT_BRANCH -> "Default branch"
        }
        CcInputPopup(
            title = title,
            initial = settings.text(editing),
            hint = if (editing == StringSetting.GIT_DEFAULT_BRANCH) "Branch" else "Value",
            isValid = { true },
            onSave = { value ->
                onSettingsChange(settings.withText(editing, value))
                editingString = null
            },
            onDismiss = { editingString = null },
        )
    }

    if (confirmClearCaches) {
        CcConfirmPopup(
            title = "Clear caches?",
            message = "Cached build and editor files will be deleted. Projects are kept.",
            confirmText = "Clear",
            destructive = true,
            onConfirm = {
                confirmClearCaches = false
                scope.launch {
                    live = facts.clearCaches()
                    toast("Caches cleared")
                }
            },
            onDismiss = { confirmClearCaches = false },
        )
    }
    if (confirmDeleteTools) {
        CcConfirmPopup(
            title = "Delete build tools?",
            message = "You can download them again.",
            confirmText = "Delete",
            destructive = true,
            onConfirm = {
                confirmDeleteTools = false
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        ToolchainHolder.deleteEverything(context)
                    }
                    toast(if (ok) "Build tools deleted" else "Nothing to delete")
                    refreshKey++
                }
            },
            onDismiss = { confirmDeleteTools = false },
        )
    }
    if (confirmSignOut) {
        CcConfirmPopup(
            title = "Sign out of GitHub?",
            message = "The stored token will be removed from this phone.",
            confirmText = "Sign out",
            destructive = true,
            onConfirm = {
                confirmSignOut = false
                tokenStore.clear()
                githubToken = null
                onGitHubChanged()
                toast("Disconnected from GitHub")
            },
            onDismiss = { confirmSignOut = false },
        )
    }

    val soon = comingSoon
    if (soon != null) {
        CcPopup(
            title = "Coming soon",
            onDismiss = { comingSoon = null },
            actions = {
                CcPopupButton("OK", onClick = { comingSoon = null })
            },
        ) {
            Text(
                text = "$soon is not available in this build yet.",
                color = LocalCcColors.current.textSoft,
                fontSize = 13.sp,
                fontFamily = Sans,
            )
        }
    }
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        android.widget.Toast.makeText(context, "No app can open this link", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** Exposed for the settings tests that pin the wording of the fixed auto-save row. */
internal fun toggleStateLabel(on: Boolean): String = if (on) "On" else "Off"

/**
 * One option's label, ticked when it is the choice in force. The tick is the cue that survives
 * without colour: weight and accent already mark the chosen row, and a tick says the same thing to
 * anyone who cannot tell those apart.
 */
internal fun optionLabel(choice: String, selected: Boolean, unit: String): String =
    (if (selected) "✓ " else "") + choice + unit
