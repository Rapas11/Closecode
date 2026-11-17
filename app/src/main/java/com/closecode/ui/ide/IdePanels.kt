package com.closecode.ui.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closecode.build.LogcatReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.closecode.ui.components.OutlineButton
import com.closecode.ui.components.PrimaryButton
import com.closecode.ui.components.ScreenCard
import com.closecode.ui.components.TextLink
import com.closecode.ui.theme.LocalPageColors
import com.closecode.ui.theme.Mono
import com.closecode.ui.theme.Sans
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Spec 7 logcat levels. Verbose is muted, Debug accent, Info green, Warn amber, Error red. */
enum class LogLevel(val label: String, val letter: Char) {
    VERBOSE("Verbose", 'V'),
    DEBUG("Debug", 'D'),
    INFO("Info", 'I'),
    WARN("Warn", 'W'),
    ERROR("Error", 'E'),
}

/** One logcat row. [formatted] matches the spec's `HH:mm:ss.SSS L/Tag: message`. */
data class LogLine(
    val level: LogLevel,
    val tag: String,
    val message: String,
    val time: String = NOW.format(LocalTime.now()),
) {
    val formatted: String get() = "$time ${level.letter}/$tag: $message"
    val sortableLevel: Int get() = level.ordinal

    companion object {
        private val NOW: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}

/** Spec 7: the log is capped at 1,000 lines. */
const val LOGCAT_MAX_LINES = 1_000

/**
 * Appends while enforcing the cap. Dropping the oldest lines is one array copy of at most a
 * thousand elements, which is cheap enough per line and keeps the bound strict: the list never
 * holds more than [LOGCAT_MAX_LINES], rather than drifting up to a batch threshold.
 */
fun MutableList<LogLine>.appendCapped(line: LogLine) {
    add(line)
    if (size > LOGCAT_MAX_LINES) {
        // Excess is usually 1, so this clears a short prefix and shifts the rest once.
        subList(0, size - LOGCAT_MAX_LINES).clear()
    }
}

/**
 * How far through a build a step is.
 *
 * DONE means the step finished. FAILED is only ever drawn on the step that actually stopped
 * the chain — never on a step that finished before it — so a red mark always names where the
 * build ended rather than colouring finished work.
 */
internal enum class StepState { PENDING, RUNNING, DONE, FAILED }

/** Which part of the sweep a build is in, in the order it happens. */
enum class BuildPhase { IDLE, SYMBOLS, FILES, DONE }

/** The steps a build goes through, named after what they actually do. */
internal fun buildStepLabels(fileCount: Int): List<String> = listOf(
    "Read project symbols",
    when (fileCount) {
        0 -> "No Kotlin files"
        1 -> "Analyse 1 file"
        else -> "Analyse $fileCount files"
    }
)

/**
 * Which step each phase of a build is in.
 *
 * One number would have been tidier — divide the bar into equal shares — but it would have been
 * wrong. Reading the project's symbols is a single quick pass over every file, while analysing them
 * is the long haul, so on a real project the first step is finished long before a half-full bar.
 * Tracking the phase instead of guessing at a fraction is what lets the list say something true.
 */
internal fun buildStepStates(phase: BuildPhase): List<StepState> = when (phase) {
    BuildPhase.IDLE -> listOf(StepState.PENDING, StepState.PENDING)
    BuildPhase.SYMBOLS -> listOf(StepState.RUNNING, StepState.PENDING)
    BuildPhase.FILES -> listOf(StepState.DONE, StepState.RUNNING)
    BuildPhase.DONE -> listOf(StepState.DONE, StepState.DONE)
}

/** The length a build is reported in, so a sub-second check does not read as "0 ms". */
internal fun formatBuildTime(elapsedMs: Long): String =
    if (elapsedMs < 1000) {
        "$elapsedMs ms"
    } else {
        String.format(java.util.Locale.US, "%.1f s", elapsedMs / 1000.0)
    }

/**
 * The app's package name from its manifest, or null when no manifest is loaded. Reads the
 * `package` attribute rather than guessing from the folder, because the folder is the reader's
 * words and the attribute is the system's.
 */
internal fun manifestPackageOf(manifest: String?): String? {
    if (manifest.isNullOrBlank()) return null
    val match = Regex("""package\s*=\s*["']([^"']+)["']""").find(manifest)
    return match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
}

/**
 * The app's version from its Gradle file, or null when it is not declared there. Accepts both
 * quoted styles and ignores surrounding configuration, because the line sits among other lines
 * that look almost like it.
 */
internal fun gradleVersionOf(buildFile: String?): String? {
    if (buildFile.isNullOrBlank()) return null
    val match = Regex("""(?m)^\s*versionName\s*=?\s*["']([^"']+)["']""").find(buildFile)
    return match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
}

private fun countOf(n: Int, one: String, many: String): String =
    "$n ${if (n == 1) one else many}"

/**
 * The one line that says whether the project's checks passed.
 *
 * Counts and time come from the sweep that just ran, so this is a report rather than a mood. The
 * failing case says the errors are in the marked lines, because that is where they can be acted on
 * — the panel opens the Problems sheet from a tap, and the editor has already underlined them.
 *
 * The sweep is the app's own code check, not a build: it produces no APK, so the line says
 * "checks" rather than promising a build the run never made.
 */
internal fun buildResultLine(errorCount: Int, warningCount: Int, elapsedMs: Long): String {
    val time = formatBuildTime(elapsedMs)
    return when {
        errorCount > 0 -> "CHECKS FAILED · ${countOf(errorCount, "error", "errors")}, " +
            "${countOf(warningCount, "warning", "warnings")} in $time. Open the marked lines to fix."
        warningCount > 0 -> "CHECKS PASSED · ${countOf(warningCount, "warning", "warnings")} in $time"
        else -> "CHECKS PASSED · 0 errors in $time"
    }
}

/**
 * The APK the install rows may touch: the file the build engine recorded, and only while that
 * file still exists on disk.
 *
 * Nothing is guessed from the project tree. A cloned project can carry any apk at the
 * conventional output path, and an earlier version of this screen treated exactly that file as
 * a build result — one user installed a stray apk from a clone believing it was the app they
 * had asked to build. With no record from the engine there is no install, open or share row.
 */
internal fun resolveBuiltApk(recordedPath: String?): java.io.File? =
    recordedPath?.let { java.io.File(it) }?.takeIf { it.isFile }

/**
 * Spec 8's shared file name: `<appname>-debug-<versionName>.apk`, with only characters a
 * file system accepts. A blank name still yields a usable file instead of "-debug-.apk".
 */
internal fun sharedApkName(appName: String, versionName: String): String {
    val safe = appName.replace(Regex("[^A-Za-z0-9._-]"), "-").trim('-').ifBlank { "app" }
    val version = versionName.trim().ifBlank { "1.0" }
    return "$safe-debug-$version.apk"
}

/**
 * The way out of Logcat and Build. Neither panel has a path bar, so without this the bottom
 * navigation was the only escape from a screen the top bar's build button had just opened.
 */
@Composable
internal fun PanelBackBar(title: String, onBack: () -> Unit) {
    val c = LocalPageColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.closecode.ui.components.DesignBackButton(onClick = onBack)
        Text(
            text = title,
            color = c.mock.text,
            fontSize = 18.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Spec 7 Logcat panel. Two sources, never mixed:
 *
 * - App log: `logcat -d`, filtered by the package the user last opened. Android only
 *   gives an ordinary app its own lines, so when the filter finds nothing the panel says
 *   exactly that instead of inventing lines. Refresh re-reads the system log.
 * - CloseCode log: the app's own analysis and build events, which always exist offline.
 *
 * Both share the level chips, the search box and Copy.
 */
@Composable
fun IdeLogcatPanel(
    lines: List<LogLine>,
    modifier: Modifier = Modifier,
    filter: LogLevel? = null,
    onFilterChange: (LogLevel?) -> Unit = {},
    onBack: () -> Unit = {},
    appPackage: String? = null,
) {
    val c = LocalPageColors.current
    val clipboard = LocalClipboardManager.current
    var appMode by remember(appPackage) { mutableStateOf(appPackage != null) }
    var appLevel by remember { mutableStateOf<LogcatReader.Level?>(null) }
    var query by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var snapshot by remember(appPackage) {
        mutableStateOf(LogcatReader.Snapshot(emptyList(), null))
    }
    var reading by remember { mutableStateOf(false) }

    LaunchedEffect(appPackage, refresh, appMode) {
        if (appMode && appPackage != null) {
            reading = true
            snapshot = withContext(Dispatchers.IO) { LogcatReader.read(appPackage) }
            reading = false
        }
    }

    val visible = remember(lines, filter) {
        if (filter == null) lines else lines.filter { it.level == filter }
    }
    val appVisible = remember(snapshot, appLevel, query) {
        LogcatReader.visible(snapshot.lines, appLevel, query)
    }

    Column(modifier.fillMaxSize().background(c.mock.page)) {
        PanelBackBar("Logcat", onBack)
        if (appPackage != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip("App log", appMode) { appMode = true }
                FilterChip("CloseCode log", !appMode) { appMode = false }
            }
        }
        if (appMode && appPackage != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip("All", appLevel == null) { appLevel = null }
                FilterChip("Errors", appLevel == LogcatReader.Level.Error) {
                    appLevel = LogcatReader.Level.Error
                }
                FilterChip("Warnings", appLevel == LogcatReader.Level.Warning) {
                    appLevel = LogcatReader.Level.Warning
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.panel2)
                        .border(1.dp, c.mock.divider, RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    if (query.isEmpty()) {
                        Text("Search", color = c.mock.muted, fontSize = 12.sp, fontFamily = Sans)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.mock.text, fontSize = 12.sp, fontFamily = Mono),
                        cursorBrush = SolidColor(c.mock.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TextLink("Refresh", onClick = { refresh++ })
                TextLink(
                    "Copy",
                    onClick = {
                        val text = appVisible.joinToString("\n") { it.text }
                        if (text.isNotBlank()) clipboard.setText(AnnotatedString(text))
                    },
                )
            }
            if (reading) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = c.mock.accent,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Reading the system log…", color = c.mock.muted, fontSize = 12.sp, fontFamily = Sans)
                }
            }
            snapshot.note?.let { note ->
                Text(
                    text = note,
                    color = c.amber,
                    fontSize = 12.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                if (appVisible.isEmpty() && snapshot.note == null) {
                    Text(
                        text = "No lines from this app yet. Open it, use it, then tap Refresh.",
                        color = c.mock.muted,
                        fontSize = 13.sp,
                        fontFamily = Mono,
                        textAlign = TextAlign.Center,
                        lineHeight = 20.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(40.dp),
                    )
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        appVisible.forEach { entry ->
                            Text(
                                text = entry.text,
                                color = when (entry.level) {
                                    LogcatReader.Level.Error -> c.mock.danger
                                    LogcatReader.Level.Warning -> c.amber
                                    LogcatReader.Level.Info -> c.mock.green
                                    LogcatReader.Level.Other -> c.mock.muted
                                },
                                fontSize = 12.sp,
                                fontFamily = Mono,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 2.dp),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(c.mock.divider.copy(alpha = 0.45f)),
                            )
                        }
                    }
                }
            }
            return@Column
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip("All", filter == null) { onFilterChange(null) }
            for (level in LogLevel.entries) {
                FilterChip(level.label, filter == level) { onFilterChange(level) }
            }
        }

        Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (visible.isEmpty()) {
                Text(
                    text = "Run the app to see logs.",
                    color = c.mock.muted,
                    fontSize = 13.sp,
                    fontFamily = Mono,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(40.dp),
                )
                return@Column
            }
            Column(Modifier.fillMaxWidth()) {
                visible.forEach { line ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                    ) {
                        Text(
                            text = line.formatted,
                            color = when (line.level) {
                                LogLevel.INFO -> c.mock.green
                                LogLevel.WARN -> c.amber
                                LogLevel.ERROR -> c.mock.danger
                                LogLevel.DEBUG -> c.mock.accent
                                LogLevel.VERBOSE -> c.mock.muted
                            },
                            fontSize = 13.sp,
                            fontFamily = Mono,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.mock.divider.copy(alpha = 0.45f)))
                }
            }
        }
    }
}

/** What the build panel shows when the project check stopped a build. */
data class BlockedInfo(
    val title: String,
    val lines: List<String>,
)

/** One step of the real build, already timed and stated. */
internal data class BuildStepUi(
    val label: String,
    val state: StepState,
    val millis: Long? = null,
)

/**
 * Spec 7 Build panel: the app header, a result bar, one row per phase of the compile check
 * with its measured time, and the actions that mean something.
 *
 * This is a real check, not a Gradle build: there is no Gradle daemon inside an Android app and
 * there never will be, so the panel runs the app's own Kotlin analyser across the project's files
 * and reports what it genuinely found. The old version of this panel named Gradle tasks it never
 * ran and walked them on a timer, which is worse than useless — it looked like a build log without
 * being one. Everything drawn here now comes from the sweep: the bar from the files it has done,
 * the steps from the phase it is in, and the result line from the counts and time it measured.
 *
 * Two spec rows appear only when a real APK exists: Share APK and Open app / install.
 * With no APK there is nothing to share or launch, so the rows stay hidden rather than
 * decorative — the primary button is View errors on a failed build and Run checks otherwise.
 */
@Composable
internal fun IdeBuildPanel(
    appName: String,
    packageName: String?,
    version: String?,
    building: Boolean,
    errorCount: Int,
    warningCount: Int,
    elapsedMs: Long,
    phase: BuildPhase,
    fileCount: Int,
    progress: Float,
    symbolsMs: Long = 0L,
    filesMs: Long = 0L,
    hasBuilt: Boolean = false,
    errors: List<ProjectDiagnostic> = emptyList(),
    blocked: BlockedInfo? = null,
    // The real build's state. Ignored only by older callers that still draw the
    // analysis sweep; the Build screen always passes all of these.
    buildSteps: List<BuildStepUi> = emptyList(),
    buildFailed: Boolean = false,
    buildResult: String? = null,
    buildResultOk: Boolean = false,
    primaryLabel: String? = null,
    onCopyBlockedList: () -> Unit = {},
    onOpenProjectSettings: () -> Unit = {},
    onRun: () -> Unit,
    onCancel: () -> Unit = {},
    onViewErrors: () -> Unit = {},
    onOpenLog: () -> Unit = {},
    onOpenFile: (String, Int) -> Unit = { _, _ -> },
    onAskAi: (ProjectDiagnostic) -> Unit = {},
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    // Phase 3: present only when the engine produced a real APK. Null hides every
    // install row, so an unbuilt project can never show a decorative Open button.
    apkName: String? = null,
    installLabel: String? = null,
    installNote: String? = null,
    appInstalled: Boolean = false,
    onInstall: () -> Unit = {},
    onOpenApp: () -> Unit = {},
    onShareApk: () -> Unit = {},
    // Only a signature conflict needs this: Android's own uninstall screen, then install.
    onUninstall: (() -> Unit)? = null,
) {
    val c = LocalPageColors.current
    val failed = errorCount > 0 || buildFailed
    // While nothing is running the bar shows the whole sweep: full on a clean project, and stopped
    // where it got to on one that failed, so the last state is still visible rather than snapping
    // back to empty the moment the button is released.
    val fraction = when {
        building -> progress.coerceIn(0f, 1f)
        failed -> 1f
        else -> 1f
    }

    // A build must survive leaving the app: the sweep continues either way, but the screen
    // going dark halfway through is how a finished build gets missed.
    val view = LocalView.current
    DisposableEffect(building) {
        view.keepScreenOn = building
        onDispose { view.keepScreenOn = false }
    }

    Column(modifier.fillMaxSize().background(c.mock.page)) {
        PanelBackBar("Build", onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The app being built: icon tile, name, and package with version underneath.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.mock.blueBg),
                    contentAlignment = Alignment.Center,
                ) {
                    CcIcon(CcIcons.Android, c.mock.blue, 24.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = appName,
                        color = c.mock.accent,
                        fontSize = 15.sp,
                        fontFamily = Sans,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${packageName ?: "—"} · v${version ?: "—"}",
                        color = c.textMuted,
                        fontSize = 11.sp,
                        fontFamily = Mono,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (building) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(c.panel2),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(c.mock.accent),
                    )
                }
            }

            if (blocked != null && !building) {
                // The project check stopped the build: what the app is missing, listed, with
                // the two things the reader can do about it — copy the list, or open the
                // settings that hold the fix.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.mock.dangerBg)
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CcIcon(CcIcons.Warning, c.mock.danger, 16.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = blocked.title,
                            color = c.mock.danger,
                            fontSize = 13.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    blocked.lines.take(12).forEach { line ->
                        Text(
                            text = "· $line",
                            color = c.mock.text,
                            fontSize = 12.sp,
                            fontFamily = Sans,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (blocked.lines.size > 12) {
                        Text(
                            text = "… and ${blocked.lines.size - 12} more",
                            color = c.mock.muted,
                            fontSize = 12.sp,
                            fontFamily = Sans,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BlockedButton(label = "Copy list", onClick = onCopyBlockedList)
                        BlockedButton(label = "Open project settings", onClick = onOpenProjectSettings)
                    }
                }
            }

            if (buildResult != null && !building) {
                // The real build's result: one sentence with its time and size, green only
                // when an APK was signed.
                Row(
                    Modifier
                        .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
                        .background(if (buildResultOk) c.mock.successBg else c.mock.dangerBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (buildResultOk) {
                        CcIcon(CcIcons.Check, c.mock.green, 16.dp)
                    } else {
                        CcIcon(CcIcons.Warning, c.mock.danger, 16.dp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = buildResult,
                        color = if (buildResultOk) c.mock.green else c.mock.danger,
                        fontSize = 13.sp,
                        fontFamily = Sans,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else if (hasBuilt && !building && blocked == null) {
                // The result bar: green success or dark-red failure with what it found and
                // how long honesty took.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (failed) c.mock.dangerBg else c.mock.successBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (failed) {
                        CcIcon(CcIcons.Warning, c.mock.danger, 16.dp)
                    } else {
                        CcIcon(CcIcons.Check, c.mock.green, 16.dp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (failed) {
                            "Checks failed · $errorCount ${if (errorCount == 1) "error" else "errors"}"
                        } else {
                            "Checks passed · ${formatBuildTime(elapsedMs)}"
                        },
                        color = if (failed) c.mock.danger else c.mock.green,
                        fontSize = 13.sp,
                        fontFamily = Sans,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            // One row per build step with its measured time. The real chain's rows win;
            // the analysis sweep's rows remain the fallback for older callers.
            val labels = buildStepLabels(fileCount)
            val times = listOf(symbolsMs, filesMs)
            val rows = if (buildSteps.isNotEmpty()) {
                buildSteps
            } else {
                buildStepStates(phase).mapIndexed { index, state ->
                    BuildStepUi(
                        label = labels[index],
                        state = state,
                        millis = if (hasBuilt) times.getOrElse(index) { 0L } else null,
                    )
                }
            }
            rows.forEach { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (row.state) {
                        StepState.DONE -> CcIcon(CcIcons.Check, c.mock.green, 15.dp)
                        StepState.FAILED -> CcIcon(CcIcons.Warning, c.mock.danger, 15.dp)
                        StepState.RUNNING -> CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = c.mock.text,
                            strokeWidth = 2.dp,
                        )
                        StepState.PENDING -> Box(
                            Modifier
                                .size(8.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(c.textFaint),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = row.label,
                        color = when (row.state) {
                            StepState.PENDING -> c.textFaint
                            StepState.FAILED -> c.mock.danger
                            else -> c.mock.text
                        },
                        fontSize = 13.sp,
                        fontFamily = Sans,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (row.state == StepState.DONE) {
                        row.millis?.let { millis ->
                            Text(
                                text = formatBuildTime(millis),
                                color = c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = Mono,
                            )
                        }
                    }
                }
            }

            if (building) {
                // Destructive in red text only, never a filled red button.
                TextLink(label = "Cancel", color = c.error, onClick = onCancel)
            } else {
                PrimaryButton(
                    label = primaryLabel ?: when {
                        failed -> "View errors"
                        hasBuilt -> "Build again"
                        else -> "Run checks"
                    },
                    onClick = if (failed) onViewErrors else onRun,
                )
                if (hasBuilt) {
                    OutlineButton(label = "Build log", onClick = onOpenLog)
                    // A real APK unlocks install, launch and share. The install label
                    // carries the live state (Installing… / Needs permission / Open app).
                    if (apkName != null && !failed) {
                        if (appInstalled) {
                            PrimaryButton(label = "Open app", onClick = onOpenApp)
                        } else {
                            PrimaryButton(
                                label = installLabel ?: "Install",
                                onClick = onInstall,
                            )
                        }
                        OutlineButton(label = "Share APK", onClick = onShareApk)
                        if (installNote != null) {
                            Text(
                                text = installNote,
                                color = c.amber,
                                fontSize = 12.sp,
                                fontFamily = Sans,
                                lineHeight = 17.sp,
                            )
                        }
                        if (onUninstall != null) {
                            OutlineButton(label = "Uninstall", onClick = onUninstall)
                        }
                        Text(
                            text = apkName,
                            color = c.textFaint,
                            fontSize = 11.sp,
                            fontFamily = Mono,
                        )
                    }
                    if (blocked == null && buildResult == null) {
                        Text(
                            text = "Last check · ${formatBuildTime(elapsedMs)} · " +
                                "$errorCount ${if (errorCount == 1) "error" else "errors"}",
                            color = c.textFaint,
                            fontSize = 11.sp,
                            fontFamily = Sans,
                        )
                    }
                }
                // Failed builds list every error as a card: plain words, a file-and-line link,
                // and a door to the AI panel. Capped — a hundred-error project needs the log,
                // not a hundred cards.
                errors.take(50).forEach { row ->
                    BuildErrorCard(
                        row = row,
                        onOpenFile = onOpenFile,
                        onAskAi = { onAskAi(row) },
                    )
                }
                if (errors.size > 50) {
                    Text(
                        text = "…and ${errors.size - 50} more in the build log.",
                        color = c.textFaint,
                        fontSize = 12.sp,
                        fontFamily = Sans,
                    )
                }
            }
        }
    }
}

/** A small outline pill for the blocked card's two actions. */
@Composable
private fun BlockedButton(label: String, onClick: () -> Unit) {
    val c = LocalPageColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, c.mock.divider, RoundedCornerShape(8.dp))
            .background(c.panel2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = c.mock.text,
            fontSize = 12.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** One build failure: what it says, where it is, and a door to the AI panel. */
@Composable
private fun BuildErrorCard(
    row: ProjectDiagnostic,
    onOpenFile: (String, Int) -> Unit,
    onAskAi: () -> Unit,
) {
    val c = LocalPageColors.current
    ScreenCard {
        Text(
            text = row.diagnostic.message,
            color = c.mock.text,
            fontSize = 13.sp,
            fontFamily = Sans,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${row.fileName}:${row.diagnostic.line}",
                color = c.link,
                fontSize = 12.sp,
                fontFamily = Sans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable {
                        onOpenFile(row.fileName, row.diagnostic.line.coerceAtLeast(1))
                    },
            )
            TextLink(label = "Ask AI", onClick = onAskAi)
        }
    }
}



@Composable
private fun FilterChip(label: String, active: Boolean, onClick: () -> Unit) {
    val c = LocalPageColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (active) c.mock.accent else Color.Transparent)
            .border(1.dp, if (active) c.mock.accent else c.mock.divider, RoundedCornerShape(99.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            color = if (active) Color.White else c.mock.text,
            fontSize = 12.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
/**
 * The full build log: every error and warning with its file and line, newest check last.
 * A log the reader can tap through to the code, rather than a count they cannot act on.
 */
@Composable
internal fun BuildLogScreen(
    errors: List<ProjectDiagnostic>,
    warnings: List<ProjectDiagnostic>,
    elapsedMs: Long,
    onOpenFile: (String, Int) -> Unit,
    onBack: () -> Unit,
    onAskAi: (ProjectDiagnostic) -> Unit = {},
    /** Raw compiler/Gradle output, newest build only. */
    output: List<String> = emptyList(),
    /** True when the last build failed, even if no structured diagnostic could be parsed. */
    failed: Boolean = false,
    /** The engine's own failure line, when it has one. */
    summary: String? = null,
) {
    val c = LocalPageColors.current
    // No BackHandler here: the IDE's single ordered chain owns Back (buildLogOpen branch),
    // so a competing handler can never steal it out of order.
    Column(Modifier.fillMaxSize().background(c.mock.page)) {
        PanelBackBar("Build log", onBack)
        val structured = errors.size + warnings.size
        if (structured == 0 && output.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = when {
                        failed -> summary ?: "The build failed, but it wrote no output."
                        else -> "Clean in ${formatBuildTime(elapsedMs)} — nothing to show."
                    },
                    color = if (failed) c.mock.danger else c.textMuted,
                    fontSize = 13.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            return@Column
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (failed && !summary.isNullOrBlank()) {
                item(key = "summary") {
                    Text(
                        text = summary,
                        color = c.mock.danger,
                        fontSize = 12.sp,
                        fontFamily = Mono,
                        lineHeight = 17.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.mock.dangerBg)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            items(structured) { index ->
                val row = if (index < errors.size) {
                    errors[index] to true
                } else {
                    warnings[index - errors.size] to false
                }
                val (entry, isError) = row
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(if (isError) c.mock.dangerBg else c.mock.warningBg)
                        .clickable {
                            onOpenFile(entry.fileName, entry.diagnostic.line.coerceAtLeast(1))
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = entry.diagnostic.message,
                        color = if (isError) c.mock.danger else c.mock.warning,
                        fontSize = 12.sp,
                        fontFamily = Mono,
                        lineHeight = 17.sp,
                    )
                    Text(
                        text = "${entry.fileName}:${entry.diagnostic.line}",
                        color = c.link,
                        fontSize = 11.sp,
                        fontFamily = Sans,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    TextLink(
                        label = "Ask AI",
                        onClick = { onAskAi(entry) },
                    )
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.mock.divider))
            }
            if (output.isNotEmpty()) {
                item(key = "output-title") {
                    Text(
                        text = "BUILD OUTPUT",
                        color = c.textMuted,
                        fontSize = 11.sp,
                        fontFamily = Sans,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                items(output.size) { index ->
                    Text(
                        text = output[index],
                        color = if (output[index].contains("error", ignoreCase = true)) {
                            c.mock.danger
                        } else {
                            c.text
                        },
                        fontSize = 11.sp,
                        fontFamily = Mono,
                        lineHeight = 16.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}
