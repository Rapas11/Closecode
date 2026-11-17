package com.closecode.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closecode.ui.CcIcon
import com.closecode.ui.theme.LocalPageColors
import com.closecode.ui.theme.Sans

/**
 * The Build and Toolchain screens, rebuilt to the new design.
 *
 * Everything here is UI only. Each screen takes its state in and sends its events out, so
 * the install, download, remove and licence code stays exactly where it is and is only
 * called from the callbacks.
 *
 * The colours come from the app's own tokens, so the light and the dark theme both work;
 * the hex values in the design file are the dark theme's.
 */

// ######################################################################
// PART 1 of 6: SHARED PIECES
// ######################################################################

/** The tinted square behind a row icon. The colours are the app's own. */
internal enum class TcTile { Green, Blue, Purple, Orange, Yellow, Red, Gray }

/** The icon colour and the tile background for a tile, from the current theme. */
@Composable
private fun tileColors(tile: TcTile): Pair<Color, Color> {
    val c = LocalPageColors.current.mock
    return when (tile) {
        TcTile.Green -> c.green to c.successBg
        TcTile.Blue -> c.blue to c.blueBg
        TcTile.Purple -> c.purple to c.purpleBg
        TcTile.Orange -> c.orange to c.orangeBg
        TcTile.Yellow -> c.yellow to c.yellowBg
        TcTile.Red -> c.danger to c.dangerBg
        TcTile.Gray -> c.gray to c.grayBg
    }
}

/**
 * The page frame every Build and Toolchain screen uses: a back button and a title that do
 * not scroll away, and everything else scrolling under them.
 */
/** The "…" button that opens the overflow menu of a screen. */
@Composable
internal fun TcOverflowButton(open: () -> Unit) {
    val c = LocalPageColors.current.mock
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(c.field)
            .clickable(onClick = open),
        contentAlignment = Alignment.Center,
    ) {
        CcIcon("more", c.text, 18.dp)
    }
}

/** One action in an overflow menu. */
internal data class TcMenuAction(
    val label: String,
    val subtitle: String? = null,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The sheet an overflow menu opens. The actions that delete live here, not on the page, so
 * they cannot be hit by accident.
 */
@Composable
internal fun TcMenuSheet(
    title: String,
    actions: List<TcMenuAction>,
    onDismiss: () -> Unit,
) {
    val c = LocalPageColors.current.mock
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(c.card)
            .padding(vertical = 6.dp),
    ) {
        Text(
            text = title,
            color = c.muted,
            fontSize = 11.5.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        actions.forEach { action ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        action.onClick()
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = action.label,
                        color = if (action.danger) c.danger else c.text,
                        fontSize = 14.sp,
                        fontFamily = Sans,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (action.subtitle != null) {
                        Text(
                            text = action.subtitle,
                            color = c.muted,
                            fontSize = 11.5.sp,
                            fontFamily = Sans,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ToolchainScaffold(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    /** The "…" button in the top right, for the actions that should not be a tap away. */
    menu: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val c = LocalPageColors.current.mock
    Column(
        Modifier
            .fillMaxSize()
            .background(c.content)
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                CcIcon("back", c.text, 18.dp)
            }
            Text(
                text = title,
                color = c.text,
                fontSize = 16.sp,
                fontFamily = Sans,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = c.muted,
                    fontSize = 12.sp,
                    fontFamily = Sans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            if (menu != null) {
                Box(
                    Modifier.size(34.dp),
                    contentAlignment = Alignment.Center,
                ) { menu() }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
            content = content,
        )
    }
}

/** The small grey heading above a card. */
@Composable
internal fun TcSectionLabel(text: String) {
    val c = LocalPageColors.current.mock
    Text(
        text = text.uppercase(),
        color = c.faint,
        fontSize = 10.5.sp,
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.9.sp,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
    )
}

/** Short grey help text under a title or a card. */
@Composable
internal fun TcHelpText(text: String) {
    val c = LocalPageColors.current.mock
    Text(
        text = text,
        color = c.muted,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontFamily = Sans,
        modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
    )
}

/** The rounded card that holds one or more rows. */
@Composable
internal fun TcGroupCard(content: @Composable ColumnScope.() -> Unit) {
    val c = LocalPageColors.current.mock
    Column(
        Modifier
            .padding(horizontal = 14.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(c.card),
        content = content,
    )
}

/** The kind of status pill a row shows. */
internal enum class TcChipKind { Ok, Off, Accent }

/** A status pill: "Ready", "Installed", "Not installed", "Debug". */
@Composable
internal fun TcStatusChip(text: String, kind: TcChipKind = TcChipKind.Ok) {
    val c = LocalPageColors.current.mock
    val (fg, bg) = when (kind) {
        TcChipKind.Ok -> c.green to c.successBg
        TcChipKind.Off -> c.muted to c.field
        TcChipKind.Accent -> c.purple to c.purpleBg
    }
    Text(
        text = text,
        color = fg,
        fontSize = 10.5.sp,
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/**
 * The row every screen uses: a tinted icon tile, a title, one short grey line, and ONE
 * thing on the right — a chip, a chevron or a switch. Never two.
 */
@Composable
internal fun TcToolRow(
    icon: String,
    tile: TcTile,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    showDivider: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
) {
    val c = LocalPageColors.current.mock
    val (iconColor, tileBg) = tileColors(tile)
    Column(
        Modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(tileBg),
                contentAlignment = Alignment.Center,
            ) {
                CcIcon(icon, iconColor, 20.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = c.text,
                    fontSize = 14.sp,
                    fontFamily = Sans,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = c.muted,
                    fontSize = 11.5.sp,
                    fontFamily = Sans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailing?.invoke()
        }
        if (showDivider) HorizontalDivider(color = c.divider, thickness = 1.dp)
    }
}

/** The grey ">" on a row that opens another screen. */
@Composable
internal fun TcChevron() {
    val c = LocalPageColors.current.mock
    CcIcon("chevron", c.faint, 18.dp)
}

/** The big rounded button used for Cancel, Keep, Remove and Install. */
@Composable
internal fun TcButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
) {
    val c = LocalPageColors.current.mock
    val background = when {
        danger -> c.dangerBg
        primary -> c.accent
        else -> c.cardMuted
    }
    val foreground = when {
        danger -> c.danger
        primary -> c.onAccent
        else -> c.text
    }
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = foreground,
            fontSize = 13.5.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * The bottom card used for the choose-one, downloading and confirm steps. It looks like the
 * app's other popups, and the system back button closes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TcSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalPageColors.current.mock
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.panel,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), content = content)
    }
}

/** The title of a bottom card. */
@Composable
internal fun TcSheetTitle(title: String, subtitle: String? = null) {
    val c = LocalPageColors.current.mock
    Text(
        text = title,
        color = c.text,
        fontSize = 16.sp,
        fontFamily = Sans,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.padding(horizontal = 6.dp),
    )
    if (subtitle != null) {
        Text(
            text = subtitle,
            color = c.muted,
            fontSize = 12.sp,
            fontFamily = Sans,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 10.dp),
        )
    }
}

/** A small pill button, purple when it does something and grey when it is only a label. */
@Composable
internal fun TcPillButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit = {},
) {
    val c = LocalPageColors.current.mock
    Box(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (primary) c.accent else c.field)
            .then(if (primary) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (primary) c.onAccent else c.muted,
            fontSize = 12.5.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

// ######################################################################
// PART 2 of 6: SCREEN 1 - BUILD AND TOOLCHAIN (OVERVIEW)
// ######################################################################

/** What a row on the overview says about its tool. */
internal enum class TcToolStatus { Ready, Installed, NotInstalled, None }

/** One tool on the overview. */
internal data class TcToolEntry(
    val icon: String,
    val tile: TcTile,
    val title: String,
    val subtitle: String,
    val status: TcToolStatus,
    val onClick: () -> Unit,
)

/** Everything the overview shows. */
internal data class TcOverviewState(
    val readyToBuild: Boolean,
    val androidApi: String?,
    val gradle: String?,
    val jdk: String?,
    val androidBuild: List<TcToolEntry>,
    val terminalAndAi: List<TcToolEntry>,
    /** True while the phone is being read; the rows must not pretend to know the answer. */
    val loading: Boolean = false,
)

@Composable
internal fun ToolchainOverviewScreen(state: TcOverviewState, onBack: () -> Unit) {
    ToolchainScaffold(title = "Settings", subtitle = "Build and Toolchain", onBack = onBack) {
        item { TcSummaryCard(state) }
        item { TcSectionLabel("Android build") }
        item { TcEntryCard(state.androidBuild, state.loading) }
        item { TcSectionLabel("Tools for the terminal and AI") }
        item { TcEntryCard(state.terminalAndAi, state.loading) }
    }
}

/** The card at the top: ready to build, or setup needed, with the versions in use. */
@Composable
private fun TcSummaryCard(state: TcOverviewState) {
    val c = LocalPageColors.current.mock
    Column(
        Modifier
            .padding(start = 14.dp, end = 14.dp, top = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(c.blueBg, c.card)))
            .border(1.dp, c.border, RoundedCornerShape(22.dp))
            .padding(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (state.readyToBuild && !state.loading) c.successBg else c.field),
                contentAlignment = Alignment.Center,
            ) {
                if (state.loading) {
                    CircularProgressIndicator(
                        Modifier.size(20.dp),
                        color = c.accent,
                        strokeWidth = 2.dp,
                    )
                } else {
                    CcIcon("check", if (state.readyToBuild) c.green else c.muted, 22.dp)
                }
            }
            Column {
                Text(
                    text = when {
                        state.loading -> "Checking tools…"
                        state.readyToBuild -> "Ready to build"
                        else -> "Setup needed"
                    },
                    color = c.text,
                    fontSize = 15.5.sp,
                    fontFamily = Sans,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = when {
                        state.loading -> "Reading what is installed on this phone."
                        state.readyToBuild -> "Apps can be built on this phone."
                        else -> "Finish the tools below to build."
                    },
                    color = c.muted,
                    fontSize = 12.sp,
                    fontFamily = Sans,
                )
            }
        }
        if (!state.loading) {
            Row(
                Modifier.padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.androidApi?.let { TcStatusChip(it, TcChipKind.Accent) }
                state.gradle?.let { TcStatusChip(it, TcChipKind.Accent) }
                state.jdk?.let { TcStatusChip(it, TcChipKind.Accent) }
            }
        }
    }
}

@Composable
private fun TcEntryCard(entries: List<TcToolEntry>, loading: Boolean = false) {
    TcGroupCard {
        entries.forEachIndexed { index, entry ->
            TcToolRow(
                icon = entry.icon,
                tile = entry.tile,
                title = entry.title,
                subtitle = entry.subtitle,
                onClick = if (loading) null else entry.onClick,
                showDivider = index != entries.lastIndex,
            ) {
                if (loading) {
                    TcStatusChip("Checking…", TcChipKind.Off)
                } else {
                    when (entry.status) {
                        TcToolStatus.Ready -> TcStatusChip("Ready")
                        TcToolStatus.Installed -> TcStatusChip("Installed")
                        TcToolStatus.NotInstalled -> TcStatusChip("Not installed", TcChipKind.Off)
                        TcToolStatus.None -> TcChevron()
                    }
                }
            }
        }
    }
}

// ######################################################################
// PART 3 of 6: SCREEN 2 - BUILD SETTINGS AND STORAGE
// ######################################################################

/** What the build settings screen shows. */
internal data class TcBuildSettingsState(
    val buildCacheOn: Boolean,
    val buildTypeLabel: String,
    val downloadOverLabel: String,
)

@Composable
internal fun BuildSettingsScreen(
    state: TcBuildSettingsState,
    onBack: () -> Unit,
    onBuildCacheChange: (Boolean) -> Unit,
    onPickBuildType: () -> Unit,
    onPickDownloadOver: () -> Unit,
    onRemoveTools: () -> Unit,
) {
    val c = LocalPageColors.current.mock
    ToolchainScaffold(title = "Settings", subtitle = "Build and Toolchain", onBack = onBack) {
        item { TcSectionLabel("Build settings") }
        item {
            TcGroupCard {
                TcToolRow(
                    icon = "layers",
                    tile = TcTile.Purple,
                    title = "Build cache",
                    subtitle = "Faster repeat builds",
                    onClick = { onBuildCacheChange(!state.buildCacheOn) },
                ) {
                    Switch(
                        checked = state.buildCacheOn,
                        onCheckedChange = onBuildCacheChange,
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = c.accent,
                            checkedThumbColor = c.onAccent,
                            uncheckedTrackColor = c.track,
                            uncheckedThumbColor = c.text,
                            uncheckedBorderColor = Color.Transparent,
                            checkedBorderColor = Color.Transparent,
                        ),
                    )
                }
                TcToolRow(
                    icon = "play",
                    tile = TcTile.Green,
                    title = "Default build type",
                    subtitle = "Used on Run",
                    onClick = onPickBuildType,
                ) {
                    TcStatusChip(state.buildTypeLabel, TcChipKind.Accent)
                }
                TcToolRow(
                    icon = "down",
                    tile = TcTile.Blue,
                    title = "Download on",
                    subtitle = "Tools, libraries",
                    onClick = onPickDownloadOver,
                    showDivider = false,
                ) {
                    TcStatusChip(state.downloadOverLabel, TcChipKind.Accent)
                }
            }
        }
        item { TcSectionLabel("Storage") }
        item {
            TcGroupCard {
                TcToolRow(
                    icon = "trash",
                    tile = TcTile.Red,
                    title = "Remove tools",
                    subtitle = "Free up space",
                    onClick = onRemoveTools,
                    showDivider = false,
                ) {
                    TcChevron()
                }
            }
        }
        item { TcHelpText("Removing a pack never deletes your projects.") }
    }
}

// ######################################################################
// PART 4 of 6: SCREEN 3 - SDK MANAGER (THE SELECT DESIGN)
// ######################################################################

/** One choice in the choose card. It works for platforms and for build tools. */
internal data class TcSdkChoice(
    val id: String,
    val label: String,
    val installed: Boolean,
    val sizeMb: Int?,
    val isDefault: Boolean,
)

/** What the download step is doing. */
internal sealed interface TcSdkDownload {
    data object None : TcSdkDownload
    data class Running(val label: String, val doneMb: Int, val totalMb: Int) : TcSdkDownload
    data class Finished(val label: String, val oldLabel: String?, val oldSizeMb: Int?) : TcSdkDownload
}

/** Which choose card is open. */
internal enum class TcSdkPicker { None, Platform, BuildTools }

/** Everything the SDK Manager shows. */
internal data class TcSdkManagerState(
    val platforms: List<TcSdkChoice>,
    val buildTools: List<TcSdkChoice>,
    /** Platform tools: AGP validates this package, so it stays on the page. */
    val platformToolsInstalled: Boolean = true,
    val licencesAccepted: Boolean,
    val unusedSummary: String?,
    val picker: TcSdkPicker,
    val download: TcSdkDownload,
    /** False until the page has read what is on the phone. */
    val loaded: Boolean = true,
    /** True while platform tools download or delete, so the row can say so. */
    val platformToolsBusy: Boolean = false,
    /** A line that says what happened, when something did. */
    val message: String? = null,
)

@Composable
internal fun SdkManagerScreen(
    state: TcSdkManagerState,
    onBack: () -> Unit,
    onOpenPicker: (TcSdkPicker) -> Unit,
    onClosePicker: () -> Unit,
    onChoose: (TcSdkPicker, TcSdkChoice) -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveOld: () -> Unit,
    onKeepOld: () -> Unit,
    onRemoveUnused: () -> Unit,
    onLicences: () -> Unit,
    onPlatformTools: () -> Unit = {},
) {
    ToolchainScaffold(title = "SDK Manager", onBack = onBack) {
        item { TcHelpText("Pick what your apps build with. Tap a row to change it.") }
        if (!state.loaded) {
            item {
                Spacer(Modifier.height(8.dp))
                TcGroupCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp),
                            color = LocalPageColors.current.mock.accent,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Checking the Android SDK…",
                            color = LocalPageColors.current.mock.muted,
                            fontSize = 13.sp,
                            fontFamily = Sans,
                        )
                    }
                }
            }
            return@ToolchainScaffold
        }
        state.message?.let { line ->
            item {
                Text(
                    text = line,
                    color = LocalPageColors.current.mock.danger,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp),
                )
            }
        }

        item { TcSectionLabel("Android platform") }
        item {
            val current = state.platforms.firstOrNull { it.isDefault }
            TcGroupCard {
                TcToolRow(
                    icon = "layers",
                    tile = TcTile.Blue,
                    title = current?.label ?: "Choose a platform",
                    subtitle = if (current != null) "Default · on this phone" else "None installed",
                    onClick = { onOpenPicker(TcSdkPicker.Platform) },
                    showDivider = false,
                ) {
                    TcChevron()
                }
            }
        }

        item { Spacer(Modifier.height(6.dp)) }
        item { TcSectionLabel("Build tools") }
        item {
            val current = state.buildTools.firstOrNull { it.isDefault }
            TcGroupCard {
                TcToolRow(
                    icon = "wrench",
                    tile = TcTile.Green,
                    title = current?.label ?: "Choose build tools",
                    subtitle = if (current != null) "Default · on this phone" else "None installed",
                    onClick = { onOpenPicker(TcSdkPicker.BuildTools) },
                    showDivider = false,
                ) {
                    TcChevron()
                }
            }
        }

        // Platform tools: AGP validates the package, so it keeps its own row.
        item { Spacer(Modifier.height(6.dp)) }
        item {
            TcGroupCard {
                TcToolRow(
                    icon = "cog",
                    tile = TcTile.Blue,
                    title = "Platform tools",
                    subtitle = if (state.platformToolsInstalled) {
                        "Installed · used by local builds"
                    } else {
                        "Not installed · Gradle needs this package"
                    },
                    onClick = if (state.platformToolsInstalled || state.platformToolsBusy) {
                        null
                    } else {
                        onPlatformTools
                    },
                    showDivider = false,
                ) {
                    when {
                        state.platformToolsBusy -> CircularProgressIndicator(
                            Modifier.size(22.dp),
                            color = LocalPageColors.current.mock.accent,
                            strokeWidth = 2.5.dp,
                        )
                        state.platformToolsInstalled -> TcStatusChip("Installed")
                        else -> TcPillButton("Install", primary = true) { onPlatformTools() }
                    }
                }
            }
        }

        // Only when there is something to free.
        state.unusedSummary?.let { summary ->
            item { Spacer(Modifier.height(6.dp)) }
            item { TcSectionLabel("Clean up") }
            item {
                TcGroupCard {
                    TcToolRow(
                        icon = "trash",
                        tile = TcTile.Red,
                        title = "Remove unused",
                        subtitle = summary,
                        onClick = onRemoveUnused,
                        showDivider = false,
                    ) {
                        TcChevron()
                    }
                }
            }
        }

        item { Spacer(Modifier.height(6.dp)) }
        item { TcSectionLabel("Licences") }
        item {
            TcGroupCard {
                TcToolRow(
                    icon = "check",
                    tile = TcTile.Green,
                    title = "SDK licences",
                    subtitle = if (state.licencesAccepted) "Accepted" else "Tap to accept",
                    onClick = onLicences,
                    showDivider = false,
                ) {
                    if (state.licencesAccepted) {
                        TcChevron()
                    } else {
                        TcPillButton("Accept", primary = true) { onLicences() }
                    }
                }
            }
        }
    }

    when (val download = state.download) {
        is TcSdkDownload.Running -> TcDownloadingCard(download, onCancelDownload)
        is TcSdkDownload.Finished -> TcFinishedCard(download, onRemoveOld, onKeepOld)
        TcSdkDownload.None -> when (state.picker) {
            TcSdkPicker.Platform -> TcChooseCard(
                title = "Android platform",
                subtitle = "Tap one to use it. New ones download first.",
                items = state.platforms,
                onDismiss = onClosePicker,
            ) { onChoose(TcSdkPicker.Platform, it) }
            TcSdkPicker.BuildTools -> TcChooseCard(
                title = "Build tools",
                subtitle = "Tap one to use it. New ones download first.",
                items = state.buildTools,
                onDismiss = onClosePicker,
            ) { onChoose(TcSdkPicker.BuildTools, it) }
            TcSdkPicker.None -> Unit
        }
    }
}

/** The list card. The default row is tinted and ticked. */
@Composable
private fun TcChooseCard(
    title: String,
    subtitle: String,
    items: List<TcSdkChoice>,
    onDismiss: () -> Unit,
    onPick: (TcSdkChoice) -> Unit,
) {
    val c = LocalPageColors.current.mock
    TcSheet(onDismiss) {
        TcSheetTitle(title, subtitle)
        items.forEach { choice ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (choice.isDefault) c.cardMuted else Color.Transparent)
                    .clickable { onPick(choice) }
                    .padding(horizontal = 12.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = choice.label,
                        color = c.text,
                        fontSize = 14.5.sp,
                        fontFamily = Sans,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            choice.isDefault -> "On this phone · current default"
                            choice.installed -> "On this phone"
                            else -> "Not on phone · ${choice.sizeMb ?: "?"} MB download"
                        },
                        color = c.muted,
                        fontSize = 11.5.sp,
                        fontFamily = Sans,
                    )
                }
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (choice.isDefault) c.accent else Color.Transparent)
                        .border(
                            2.dp,
                            if (choice.isDefault) c.accent else c.border,
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (choice.isDefault) CcIcon("check", c.onAccent, 13.dp)
                }
            }
        }
    }
}

/** The progress card. It cannot be swiped away; only Cancel closes it. */
@Composable
private fun TcDownloadingCard(download: TcSdkDownload.Running, onCancel: () -> Unit) {
    val c = LocalPageColors.current.mock
    TcSheet(onDismiss = { /* only Cancel closes it */ }) {
        TcSheetTitle("Downloading ${download.label}", "Keep CloseCode open until it finishes.")
        val fraction = if (download.totalMb > 0) {
            download.doneMb / download.totalMb.toFloat()
        } else {
            0f
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp)
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = c.accent,
            trackColor = c.track,
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${download.doneMb} of ${download.totalMb} MB",
                color = c.muted,
                fontSize = 11.5.sp,
                fontFamily = Sans,
            )
            Text(
                text = "${(fraction * 100).toInt()}%",
                color = c.muted,
                fontSize = 11.5.sp,
                fontFamily = Sans,
            )
        }
        Spacer(Modifier.height(18.dp))
        TcButton("Cancel", onCancel, Modifier.fillMaxWidth().padding(horizontal = 6.dp))
    }
}

/** The done card. When an old version is left, the user is asked about it. */
@Composable
private fun TcFinishedCard(
    download: TcSdkDownload.Finished,
    onRemove: () -> Unit,
    onKeep: () -> Unit,
) {
    val c = LocalPageColors.current.mock
    TcSheet(onDismiss = onKeep) {
        Row(
            Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(c.successBg),
                contentAlignment = Alignment.Center,
            ) {
                CcIcon("check", c.green, 18.dp)
            }
            Text(
                text = "${download.label} is ready",
                color = c.text,
                fontSize = 16.sp,
                fontFamily = Sans,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        if (download.oldLabel != null) {
            Text(
                text = "It is now your default. ${download.oldLabel} is still on your phone and " +
                    "takes ${download.oldSizeMb ?: "?"} MB. Remove it?",
                color = c.muted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = Sans,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            )
            Row(
                Modifier.padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TcButton("Keep it", onKeep, Modifier.weight(1f))
                TcButton("Remove", onRemove, Modifier.weight(1f), primary = true)
            }
        } else {
            Spacer(Modifier.height(14.dp))
            TcButton("OK", onKeep, Modifier.fillMaxWidth().padding(horizontal = 6.dp), primary = true)
        }
    }
}

// ######################################################################
// PART 5 of 6: SCREEN 4 - FULL GRADLE
// ######################################################################

/** One Java version in the choose list. */
internal data class TcJdkChoice(
    val id: String,
    val label: String,
    val detail: String,
    val selected: Boolean,
)

/** Everything the Full Gradle screen shows. */
internal data class TcFullGradleState(
    val installed: Boolean,
    /** False until the page has read what is on the phone. */
    val loaded: Boolean = true,
    val details: List<Pair<String, String>>,
    val jdks: List<TcJdkChoice>,
    val packageCount: Int?,
    /** Shown while the tools install, so the wait is not silent. */
    val progressText: String? = null,
    /** Shown when the install failed. */
    val errorText: String? = null,
    /** The Java version that could be installed, when one is missing. */
    val jdkToInstall: TcJdkChoice? = null,
    /** True when the Android SDK is not ready yet. */
    val sdkMissing: Boolean = false,
)

@Composable
internal fun FullGradleScreen(
    state: TcFullGradleState,
    onBack: () -> Unit,
    onInstall: () -> Unit,
    onSelectJdk: (TcJdkChoice) -> Unit,
    onOpenPackages: () -> Unit,
    onRemove: () -> Unit,
    onInstallJdk: (TcJdkChoice) -> Unit = {},
    onOpenSdk: () -> Unit = {},
) {
    val c = LocalPageColors.current.mock
    ToolchainScaffold(title = "Full Gradle", onBack = onBack) {
        item { TcGradleStatusCard(state.installed, state.loaded) }
        if (!state.loaded) return@ToolchainScaffold
        state.errorText?.let { line ->
            item {
                Text(
                    text = line,
                    color = c.danger,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        state.progressText?.let { line ->
            item {
                Text(
                    text = line,
                    color = c.muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        if (state.sdkMissing) {
            item {
                Text(
                    text = "The Android SDK is not installed yet.",
                    color = c.muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            item {
                Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    TcButton("Open SDK manager", onOpenSdk, Modifier.fillMaxWidth())
                }
            }
        }
        if (!state.installed) {
            item {
                Box(Modifier.padding(14.dp)) {
                    TcButton("Install", onInstall, Modifier.fillMaxWidth(), primary = true)
                }
            }
            return@ToolchainScaffold
        }
        item { TcSectionLabel("Details") }
        item {
            val c = LocalPageColors.current.mock
            TcGroupCard {
                state.details.forEachIndexed { index, (label, value) ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = label,
                            color = c.muted,
                            fontSize = 12.5.sp,
                            fontFamily = Sans,
                        )
                        Text(
                            text = value,
                            color = c.text,
                            fontSize = 12.5.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (index != state.details.lastIndex) {
                        HorizontalDivider(color = c.divider, thickness = 1.dp)
                    }
                }
            }
        }
        item { TcSectionLabel("Java version") }
        item {
            val c = LocalPageColors.current.mock
            TcGroupCard {
                state.jdks.forEachIndexed { index, jdk ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelectJdk(jdk) }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = jdk.label,
                                color = c.text,
                                fontSize = 14.sp,
                                fontFamily = Sans,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = jdk.detail,
                                color = c.muted,
                                fontSize = 11.5.sp,
                                fontFamily = Sans,
                            )
                        }
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (jdk.selected) c.accent else Color.Transparent)
                                .border(
                                    2.dp,
                                    if (jdk.selected) c.accent else c.border,
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (jdk.selected) CcIcon("check", c.onAccent, 13.dp)
                        }
                    }
                    if (index != state.jdks.lastIndex) {
                        HorizontalDivider(color = c.divider, thickness = 1.dp)
                    }
                }
                state.jdkToInstall?.let { jdk ->
                    HorizontalDivider(color = c.divider, thickness = 1.dp)
                    TcToolRow(
                        icon = "down",
                        tile = TcTile.Blue,
                        title = jdk.label,
                        subtitle = jdk.detail,
                        onClick = { onInstallJdk(jdk) },
                        showDivider = false,
                    ) {
                        TcPillButton("Install", primary = true) { onInstallJdk(jdk) }
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(14.dp))
            TcGroupCard {
                TcToolRow(
                    icon = "layers",
                    tile = TcTile.Purple,
                    title = "Installed packages",
                    subtitle = state.packageCount?.let { "$it libraries" } ?: "Show what is installed",
                    onClick = onOpenPackages,
                    showDivider = false,
                ) {
                    TcChevron()
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                TcButton("Remove Gradle tools", onRemove, Modifier.fillMaxWidth(), danger = true)
            }
        }
    }
}

/** The status card at the top of the Full Gradle screen. */
@Composable
private fun TcGradleStatusCard(installed: Boolean, loaded: Boolean = true) {
    val c = LocalPageColors.current.mock
    Row(
        Modifier
            .padding(start = 14.dp, end = 14.dp, top = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(if (installed) c.successBg else c.card)
            .border(1.dp, if (installed) c.successBg else c.divider, RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!loaded) {
            CircularProgressIndicator(
                Modifier.size(20.dp),
                color = c.accent,
                strokeWidth = 2.dp,
            )
        } else {
            CcIcon("check", if (installed) c.green else c.muted, 22.dp)
        }
        Column {
            Text(
                text = when {
                    !loaded -> "Checking…"
                    installed -> "JDK and Gradle installed"
                    else -> "Not installed"
                },
                color = if (installed && loaded) c.green else c.muted,
                fontSize = 14.5.sp,
                fontFamily = Sans,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                text = when {
                    !loaded -> "Reading what is on this phone"
                    installed -> "Used for editor and CLI builds"
                    else -> "Install to build with Gradle"
                },
                color = c.muted,
                fontSize = 11.5.sp,
                fontFamily = Sans,
            )
        }
    }
}

// ######################################################################
// PART 6 of 6: SCREEN 5 - OPTIONAL PACKS
// ######################################################################

/** What a pack is doing. */
internal enum class TcPackState { NotInstalled, Installing, Installed }

/** One pack. */
internal data class TcPackEntry(
    val id: String,
    val icon: String,
    val tile: TcTile,
    val name: String,
    val subtitle: String,
    val state: TcPackState,
)

/** Everything the Optional packs screen shows. */
internal data class TcOptionalPacksState(
    val media: List<TcPackEntry>,
    val languages: List<TcPackEntry>,
)

@Composable
internal fun OptionalPacksScreen(
    state: TcOptionalPacksState,
    onBack: () -> Unit,
    onInstall: (TcPackEntry) -> Unit,
    onRemoveInstalled: (TcPackEntry) -> Unit = {},
) {
    var mediaOpen by remember { mutableStateOf(true) }
    var languagesOpen by remember { mutableStateOf(true) }

    ToolchainScaffold(title = "Optional packs", onBack = onBack) {
        item {
            TcHelpText(
                "Extra tools for the terminal and OpenCode. They install into CloseCode and " +
                    "can be removed any time.",
            )
        }
        item {
            Spacer(Modifier.height(6.dp))
            TcFoldHeader("Media", state.media.size, mediaOpen) { mediaOpen = !mediaOpen }
        }
        if (mediaOpen) {
            item { TcPackCard(state.media, onInstall, onRemoveInstalled) }
        }
        item {
            Spacer(Modifier.height(6.dp))
            TcFoldHeader("Languages", state.languages.size, languagesOpen) {
                languagesOpen = !languagesOpen
            }
        }
        if (languagesOpen) {
            item { TcPackCard(state.languages, onInstall, onRemoveInstalled) }
        }
    }
}

/** A section that folds away, so a long list does not fill the screen. */
@Composable
internal fun TcFoldHeader(
    title: String,
    count: Int,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val c = LocalPageColors.current.mock
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 22.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = c.text,
            fontSize = 14.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.ExtraBold,
        )
        Text(
            text = "$count",
            color = c.muted,
            fontSize = 12.sp,
            fontFamily = Sans,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = if (open) "Hide" else "Show",
            color = c.accent,
            fontSize = 12.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun TcPackCard(
    packs: List<TcPackEntry>,
    onInstall: (TcPackEntry) -> Unit,
    onRemoveInstalled: (TcPackEntry) -> Unit,
) {
    val c = LocalPageColors.current.mock
    TcGroupCard {
        packs.forEachIndexed { index, pack ->
            TcToolRow(
                icon = pack.icon,
                tile = pack.tile,
                title = pack.name,
                subtitle = pack.subtitle,
                showDivider = index != packs.lastIndex,
            ) {
                when (pack.state) {
                    TcPackState.Installing -> CircularProgressIndicator(
                        Modifier.size(22.dp),
                        color = c.accent,
                        strokeWidth = 2.5.dp,
                    )
                    // The installed pill opens the same remove flow the row had before.
                    TcPackState.Installed -> TcPillButton("Installed", primary = false) {
                        onRemoveInstalled(pack)
                    }
                    TcPackState.NotInstalled -> TcPillButton("Install", primary = true) {
                        onInstall(pack)
                    }
                }
            }
        }
    }
}
