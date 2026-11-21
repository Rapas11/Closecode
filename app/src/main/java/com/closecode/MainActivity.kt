package com.closecode

import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import java.io.File
import com.closecode.ui.project.headBranch
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import com.closecode.build.GradleUserProperties
import com.closecode.build.PlatformStore
import com.closecode.control.CloseCodeControl
import com.closecode.device.control.AutomationTargets
import com.closecode.overlay.OpenCodeFloatService
import com.closecode.ui.ide.OpenCodeUi
import com.closecode.ui.TargetAppPicker
import com.closecode.debug.BuildInfo
import com.closecode.debug.DebugLog
import com.closecode.debug.DebugReport
import com.closecode.debug.sharePlainText
import com.closecode.ui.ide.TerminalSessions
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.closecode.ui.HeroScreen
import com.closecode.ui.ProjectSetupScreen
import com.closecode.ui.git.GitService
import com.closecode.ui.onboarding.OnboardingScreen
import com.closecode.ui.onboarding.rememberFirstRunStore
import com.closecode.ui.ide.IdeScreen
import com.closecode.ui.model.SelectedTemplate
import com.closecode.ui.model.TemplateTab
import com.closecode.ui.project.ProjectRecord
import com.closecode.ui.settings.AccentOptions
import com.closecode.ui.settings.LocalAnimationsEnabled
import com.closecode.ui.settings.LocalSettings
import com.closecode.ui.settings.OptionSetting
import com.closecode.ui.settings.SettingsScreen
import com.closecode.device.control.ConsentNotifier
import com.closecode.ui.settings.SharedPreferencesKeyValueStore
import com.closecode.tools.JdkStore
import com.closecode.tools.ShellToolsManifest
import com.closecode.tools.ShellToolsStore
import com.closecode.ui.settings.rememberSettingsStore
import com.closecode.ui.theme.ClosecodeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var keyboardLayoutListener: android.view.ViewTreeObserver.OnGlobalLayoutListener? = null

    /** P2-1: set when a consent notification asks for the permissions screen. */
    private val agentPermissionsRequested = mutableStateOf(false)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra(ConsentNotifier.EXTRA_OPEN) == ConsentNotifier.OPEN_PERMISSIONS) {
            agentPermissionsRequested.value = true
        }
        AutomationTargets.restore(applicationContext)
        handleOpenCodeIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        OpenCodeFloatService.stop(this)
    }

    override fun onStop() {
        super.onStop()
        if (OpenCodeUi.floating && !isInPictureInPictureMode) {
            OpenCodeFloatService.start(this)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (OpenCodeUi.visible && OpenCodeUi.floating) enterOpenCodePip(immediate = true)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        OpenCodeUi.inPip = isInPictureInPictureMode
    }

    fun enterOpenCodePip(immediate: Boolean = false): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        OpenCodeUi.visible = true
        val params = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(Rational(9, 16))
            .build()
        val enter = Runnable {
            if (!isFinishing && !isDestroyed) {
                runCatching { enterPictureInPictureMode(params) }
            }
        }
        if (immediate) enter.run() else window.decorView.postDelayed(enter, 350)
        return true
    }

    private fun handleOpenCodeIntent(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_OPEN_CODE, false) != true) return
        OpenCodeUi.visible = true
        if (intent.getBooleanExtra(EXTRA_ENTER_OPEN_CODE_PIP, false)) {
            enterOpenCodePip()
        }
    }

    // Keyboard visibility from the window height, registered while attached: the visible frame
    // shrinks by the keyboard while some devices report zero inset height with a stuck visible
    // flag. Runs on the UI thread, so it writes the state directly. Re-registered on every
    // resume, so backgrounding and rotation never leave a stale reading behind.
    override fun onResume() {
        super.onResume()
        val contentView = findViewById<android.view.View>(android.R.id.content)
        keyboardLayoutListener =
            android.view.ViewTreeObserver.OnGlobalLayoutListener {
                val frame = android.graphics.Rect()
                contentView.getWindowVisibleDisplayFrame(frame)
                com.closecode.ui.ide.KeyboardVisibility.update(
                    visibleHeight = frame.height(),
                    rootHeight = contentView.rootView.height,
                )
            }.also { contentView.viewTreeObserver.addOnGlobalLayoutListener(it) }
    }

    override fun onPause() {
        keyboardLayoutListener?.let {
            findViewById<android.view.View>(android.R.id.content)
                .viewTreeObserver.removeOnGlobalLayoutListener(it)
        }
        keyboardLayoutListener = null
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The debug log gets its file and its version line before anything can record an event.
        // The switch stays off — it is turned on per session, and every start begins off.
        DebugLog.attach(filesDir, BuildInfo.label)
        com.closecode.device.ScreenshotStore.clear(applicationContext)
        CloseCodeControl.start(applicationContext)
        CrashReport.install(filesDir) { BuildInfo.label }
        // P2-1: a consent notification opens the permissions screen.
        if (intent?.getStringExtra(ConsentNotifier.EXTRA_OPEN) == ConsentNotifier.OPEN_PERMISSIONS) {
            agentPermissionsRequested.value = true
        }
        AutomationTargets.restore(applicationContext)
        handleOpenCodeIntent(intent)
        // A crash leaves its report in a file; the next launch offers it up for copying or
        // sharing instead of swallowing it. There is no logcat on a phone, so this dialog is
        // the whole report.
        val pendingCrash = CrashReport.readLast(filesDir)
        setContent {
            var crashText by rememberSaveable { mutableStateOf(pendingCrash) }
            val settingsStore = rememberSettingsStore()
            var settings by remember(settingsStore) { mutableStateOf(settingsStore.read()) }
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val shell = ShellToolsStore(
                            applicationContext,
                            ShellToolsManifest.load(applicationContext),
                        )
                        if (shell.isReady()) shell.repairPython()
                    }
                    runCatching {
                        val platform = PlatformStore(
                            applicationContext,
                            SharedPreferencesKeyValueStore(applicationContext),
                        )
                        // Android has no bash: a build-tools script that asks for it cannot run.
                        platform.repairBuildToolsScripts()
                        // A build-tools folder with binaries for another processor can never
                        // run here; it is only a broken choice, so it goes.
                        platform.removeUnusableBuildTools()
                        // A half-finished install leaves a .installer folder behind. A build
                        // that finds one fetches the package itself, which is how a phone
                        // ends up with an x86-64 package it cannot run.
                        platform.removeIncompleteInstalls()
                        val javaHome = JdkStore.selected(applicationContext)?.home
                            ?: File(applicationContext.dataDir, "file/g/lib/jvm/java-17-openjdk")
                        GradleUserProperties.ensure(
                            File(applicationContext.filesDir, "gradle/home"),
                            platform.buildToolsAapt2(),
                            javaHome.takeIf { File(it, "bin/java").isFile },
                        )
                    }
                    // The projects CloseCode generated before the template was fixed still
                    // miss an import, and every one of them fails its first build. The
                    // repair only adds an import the source uses; a project the user brought
                    // in is never touched.
                    runCatching {
                        val repository = com.closecode.ui.project.ProjectRepository(applicationContext)
                        repository.listProjects().forEach { record ->
                            com.closecode.ui.project.GeneratedProjectRepair.repair(
                                repository.projectDir(record.slug),
                                record.imported,
                            )
                        }
                    }
                }
            }
            LaunchedEffect(settings.gitName, settings.gitEmail, settings.gitDefaultBranch) {
                GitService.configure(
                    settings.gitName,
                    settings.gitEmail,
                    settings.gitDefaultBranch,
                )
            }
            // The theme is a preference, not a per-session toggle: System follows the device and
            // Dark or Light is whatever the settings screen was last left on, on every launch.
            val useDark = when (settings.theme) {
                "Dark" -> true
                "Light" -> false
                else -> isSystemInDarkTheme()
            }
            ClosecodeTheme(
                forceDark = useDark,
                accent = AccentOptions[settings.accentIndex.coerceIn(0, AccentOptions.lastIndex)],
                syntaxColors = settings.syntaxColors,
            ) {
                if (crashText != null) {
                    CrashDialog(
                        trace = crashText.orEmpty(),
                        onClose = {
                            CrashReport.clear(filesDir)
                            crashText = null
                        },
                    )
                }
                var encoded by rememberSaveable { mutableStateOf("") }
                var section by rememberSaveable { mutableStateOf("general") }
                var settingsTab by remember { mutableStateOf<TemplateTab?>(null) }
                var settingsOpenDetail by remember { mutableStateOf(false) }
                // Bumped when the GitHub account changes — a sign-in or a disconnect done on
                // the settings screen. The screens that hold a token read it when this moves,
                // so they never keep showing an account that is no longer connected.
                var githubTokenEpoch by rememberSaveable { mutableStateOf(0) }

                val repository = rememberProjectRepository()
                val firstRunStore = rememberFirstRunStore()
                val scope = rememberCoroutineScope()
                val startRoute = remember {
                    if (firstRunStore.isCompleted()) "hero" else "onboarding"
                }
                val project = ProjectCodec.decode(encoded)
                // One .closecode.json per project, so this is a directory read — off the
                // composition path and onto Dispatchers.IO.
                var recentCount by remember { mutableIntStateOf(0) }
                var recentProjects by remember { mutableStateOf<List<ProjectRecord>>(emptyList()) }
                // Every package name in use, and the project that holds it. The registry is
                // the one list; the New project screen must not answer from a shorter one.
                var packagesInUse by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
                LaunchedEffect(encoded, repository) {
                    val projects = withContext(Dispatchers.IO) { repository.listProjects() }
                    recentCount = projects.size
                    recentProjects = projects
                    packagesInUse = withContext(Dispatchers.IO) { repository.packagesInUse() }
                }

                // "Open last project" decides what a launch lands on. The system restores the last
                // one for us; this is the single place that is allowed to say no, checked once at
                // startup — a project opened later in the session must never be thrown away by it.
                LaunchedEffect(Unit) {
                    if (!settings.openLastProject) encoded = ""
                }

                // One back stack for the top-level screens. Inner panels stay explicit state
                // with an ordered BackHandler chain inside IdeScreen — they share one composition
                // and its state, which a route per panel would destroy and rebuild on every switch.
                val nav = rememberNavController()
                val backStack by nav.currentBackStackEntryAsState()
                // Back forensics: every route change lands on the stack the press log prints.
                DisposableEffect(nav) {
                    val listener = androidx.navigation.NavController.OnDestinationChangedListener {
                            _,
                            destination,
                            _,
                        ->
                        com.closecode.ui.ide.BackLog.routeChanged(destination.route)
                    }
                    nav.addOnDestinationChangedListener(listener)
                    onDispose { nav.removeOnDestinationChangedListener(listener) }
                }
                // Shells outlive the settings screen and the project switch: leaving the IDE must
                // never kill a running server just because the route changed.
                val sessionHolders = remember { mutableMapOf<String, TerminalSessions>() }
                val terminalSessions =
                    sessionHolders.getOrPut(project?.id ?: "") { TerminalSessions() }
                // Set by the IDE as edits land; read when leaving it.
                var ideDirty by rememberSaveable { mutableStateOf(false) }

                // Opening a project lands on the IDE route, unless already there (cloning from
                // inside swaps the record under the same route, keyed by slug below).
                fun openEncoded(value: String) {
                    encoded = value
                    if (backStack?.destination?.route != "ide") nav.navigate("ide")
                }

                // Opening is what makes a project recent. Update the row before leaving Home so
                // its "2 days ago" fallback becomes "today" immediately, then persist the same
                // timestamp off the main thread.
                fun openRecord(record: ProjectRecord) {
                    val now = System.currentTimeMillis()
                    val opened = record.copy(lastOpened = now)
                    recentProjects = (listOf(opened) + recentProjects.filterNot { it.id == opened.id })
                        .sortedByDescending { it.lastOpened }
                    openEncoded(encodeRecord(opened))
                    scope.launch(Dispatchers.IO) {
                        runCatching { repository.touch(record.slug, now) }
                    }
                }

                CompositionLocalProvider(
                    LocalSettings provides settings,
                    LocalAnimationsEnabled provides settings.animations,
                ) {
                    Box(Modifier.fillMaxSize()) {
                    NavHost(navController = nav, startDestination = startRoute) {
                        composable("onboarding") {
                            OnboardingScreen(
                                onDone = {
                                    firstRunStore.complete()
                                    if (nav.previousBackStackEntry == null) {
                                        nav.navigate("hero") {
                                            popUpTo("onboarding") { inclusive = true }
                                        }
                                    } else {
                                        nav.popBackStack()
                                    }
                                },
                            )
                        }
                        composable("hero") {
                            // First Back warns, second within 2 s exits. Never from an inner
                            // screen: those pop their own routes first.
                            val context = LocalContext.current
                            var lastBack by rememberSaveable { mutableStateOf(0L) }
                            BackHandler {
                                com.closecode.ui.ide.BackLog.press("hero", "branch=exit-guard")
                                val now = System.currentTimeMillis()
                                if (now - lastBack < 2000) {
                                    (context as? android.app.Activity)?.finish()
                                } else {
                                    lastBack = now
                                    android.widget.Toast.makeText(
                                        context,
                                        "Press back again to exit",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                                HeroScreen(
                                    recentProjects = recentProjects,
                                    packagesInUse = packagesInUse,
                                    tokenEpoch = githubTokenEpoch,
                                    branchOf = { record -> repository.headBranch(record.slug) },
                                    onGitHubChanged = { githubTokenEpoch++ },
                                    onDeleteProject = { record ->
                                        scope.launch {
                                            withContext(Dispatchers.IO) { repository.delete(record.slug) }
                                            recentProjects = withContext(Dispatchers.IO) {
                                                repository.listProjects()
                                            }
                                        }
                                    },
                                onProjectCreated = { name, selection, templateName, config ->
                                    // Scaffold and register first. If setup is interrupted, the
                                    // project is already in Recents and can be opened again.
                                    // File creation and the registry write run off the main
                                    // thread so typing and the keyboard never freeze.
                                    val outcome = withContext(Dispatchers.IO) {
                                        runCatching {
                                            repository.create(name, selection, config)
                                        }
                                    }
                                    outcome.fold(
                                        onSuccess = { record ->
                                            encoded = ProjectCodec.encode(
                                                Project(
                                                    record.name,
                                                    selection,
                                                    templateName,
                                                    config,
                                                    slug = record.slug,
                                                    id = record.id,
                                                ),
                                            )
                                            // The project is checked right away: the setup
                                            // screen verifies what the project needs and
                                            // downloads anything that is missing before the
                                            // editor opens.
                                            nav.navigate("project-setup")
                                            null
                                        },
                                        onFailure = { failure ->
                                            failure.message ?: "Could not create the project."
                                        },
                                    )
                                },
                                // A clone already owns its directory and its record, so it carries
                                // its own slug rather than deriving one from the name.
                                onProjectCloned = { record -> openRecord(record) },
                                onOpenProject = { record -> openRecord(record) },
                            )
                        }

                        composable("project-setup") {
                            val current = project
                            if (current == null) {
                                LaunchedEffect(Unit) { nav.popBackStack("hero", false) }
                            } else {
                                ProjectSetupScreen(
                                    project = current,
                                    onReady = {
                                        nav.navigate("ide") {
                                            popUpTo("project-setup") { inclusive = true }
                                        }
                                    },
                                    onCancel = { nav.popBackStack("hero", false) },
                                )
                            }
                        }

                        composable("recent") {
                            RecentProjectsRoute(
                                repository = repository,
                                onOpen = { record -> openRecord(record) },
                                onBack = { nav.popBackStack() },
                            )
                        }

                        composable("settings") {
                            SettingsScreen(
                                activeId = section,
                                onActiveChange = { section = it },
                                onBack = { nav.popBackStack() },
                                settings = settings,
                                onSettingsChange = { settings = settingsStore.write(it) },
                                onGitHubChanged = { githubTokenEpoch++ },
                                onOpenSetupGuide = { nav.navigate("onboarding") },
                                templateTab = settingsTab,
                                openDetail = settingsOpenDetail,
                                openAgentPermissions = agentPermissionsRequested.value,
                                onAgentPermissionsConsumed = { agentPermissionsRequested.value = false },
                            )
                        }

                        composable("ide") {
                            val current = project
                            if (current == null) {
                                // Deep in the stack with nothing open (e.g. after a process
                                // death): back out rather than showing an empty IDE.
                                LaunchedEffect(Unit) { nav.popBackStack("hero", false) }
                            } else {
                                // Keyed on the project, not on composable identity. Cloning from
                                // inside the IDE swaps `project` while this route stays put, and
                                // every per-project holder would otherwise carry the old
                                // project's contents into the new.
                                key(current.id) {
                                    IdeScreen(
                                        projectName = current.name,
                                        templateName = current.templateName,
                                        projectId = current.id,
                                        slug = current.slug,
                                        repository = repository,
                                        tokenEpoch = githubTokenEpoch,
                                        onOpenSettings = { tab ->
                                            section = "general"
                                            settingsTab = tab
                                            settingsOpenDetail = false
                                            nav.navigate("settings")
                                        },
                                        onOpenTerminalSettings = {
                                            section = "terminal"
                                            settingsTab = null
                                            settingsOpenDetail = true
                                            nav.navigate("settings")
                                        },
                                        onExit = { nav.popBackStack("hero", false) },
                                        onDirtyChange = { ideDirty = it },
                                        terminalSessions = terminalSessions,
                                        // A clone already owns its directory and its record, so it
                                        // carries its own slug rather than deriving one from the
                                        // name — and it lands here, in the IDE, without the hero
                                        // screen in between.
                                        onProjectCloned = { record ->
                                            openRecord(record)
                                        },
                                        onToggleTheme = {
                                            val next = when (settings.theme) {
                                                "System" -> "Dark"
                                                "Dark" -> "Light"
                                                else -> "System"
                                            }
                                            settings = settingsStore.write(
                                                settings.withOption(OptionSetting.THEME, next),
                                            )
                                        },
                                        projectRecords = recentProjects,
                                        onOpenProject = { record ->
                                            openRecord(record)
                                        },
                                        onNewProject = {
                                            nav.navigate("hero") {
                                                popUpTo("ide") { inclusive = true }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    TargetPickerHost()
                    if (com.closecode.device.AutomationStatus.active) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "CloseCode is controlling this device",
                                modifier = Modifier.fillMaxWidth(0.78f),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            TextButton(onClick = { com.closecode.device.AutomationStatus.stop() }) {
                                Text("Stop")
                            }
                        }
                    }
                    }
                }

            }
        }
    }

    companion object {
        const val EXTRA_OPEN_OPEN_CODE = "closecode.open_opencode"
        const val EXTRA_ENTER_OPEN_CODE_PIP = "closecode.open_opencode_pip"
    }

    private fun encodeRecord(record: ProjectRecord): String = ProjectCodec.encode(
        Project(
            name = record.name,
            selection = SelectedTemplate(record.tab, record.templateIndex),
            templateName = record.templateName,
            config = record.config,
            // The record's own id, not one re-derived from the name: a cloned project's folder is
            // named when the slug is reserved, and re-slugifying could point at a different one.
            slug = record.slug,
            id = record.id,
        )
    )
}

@Composable
private fun TargetPickerHost() {
    val context = LocalContext.current
    val request by AutomationTargets.request.collectAsState()
    val current = request ?: return
    TargetAppPicker(
        projectName = current.projectName,
        suggestedPackage = current.suggestedPackage,
        onDismiss = { AutomationTargets.dismiss(context, current.projectId) },
        onSelected = { app ->
            AutomationTargets.select(
                context,
                current.projectId,
                current.suggestedPackage,
                app.packageName,
            )
        },
    )
}

/**
 * The previous run's crash, offered for copying or sharing. Plain Material styling on purpose:
 * this shows above every screen including a broken one, so it reads nothing from the app's own
 * theme. The report already starts with the version line and ends with the last breadcrumbs.
 */
@Composable
private fun CrashDialog(trace: String, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("CloseCode stopped last time", fontSize = 17.sp) },
        text = {
            Text(
                text = trace.take(2000),
                fontSize = 11.sp,
                maxLines = 14,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(trace))
                    onClose()
                },
            ) { Text("Copy report") }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
            TextButton(
                onClick = {
                    sharePlainText(context, "CloseCode debug report", DebugReport.compose(context))
                },
            ) { Text("Share") }
                TextButton(onClick = onClose) { Text("Dismiss") }
            }
        },
    )
}