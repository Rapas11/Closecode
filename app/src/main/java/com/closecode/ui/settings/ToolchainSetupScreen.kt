package com.closecode.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closecode.build.ToolchainDownloadService
import com.closecode.build.ToolchainHolder
import com.closecode.build.ToolchainManifest
import com.closecode.build.ToolchainState
import com.closecode.build.ToolchainStore
import com.closecode.ui.CcIcon
import com.closecode.ui.theme.LocalPageColors
import com.closecode.ui.theme.Sans
import kotlinx.coroutines.launch

/**
 * First-setup download: the one-time build-tools pack. Exactly the spec's five states —
 * Not installed, Downloading, Checking, Ready, Error — with real numbers, a resumable
 * download that runs in [ToolchainDownloadService] so it survives leaving this screen,
 * Wi-Fi only unless the user allows mobile data, and checksums verified before any file
 * is used.
 */
@Composable
fun ToolchainSetupScreen(
    store: ToolchainStore,
    onClose: () -> Unit,
    onDone: () -> Unit = {},
) {
    val c = LocalPageColors.current.mock
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by store.state.collectAsState()
    val toolchain = remember(context) { ToolchainManifest.load(context) }
    val is64Bit = remember { Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } }
    var allowMobile by remember { mutableStateOf(store.mobileAllowed()) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Measured per state so "Free space now" refreshes after a download changes it.
    val freeBytes = remember(state) { context.filesDir.usableSpace }
    val tooLow = freeBytes < ToolchainStore.FREE_SPACE_NEEDED_BYTES
    // A paused download leaves its bytes behind; say so and offer to carry on from there.
    val partialBytes = remember(state) { store.partialBytes() }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    fun startDownload() {
        if (Build.VERSION.SDK_INT >= 33 && !ToolchainDownloadService.notificationsAllowed(context)) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ToolchainDownloadService.start(context)
    }

    ToolchainScaffold(
        title = "Build tools",
        subtitle = "First-time setup",
        onBack = onClose,
    ) {
        if (!is64Bit) {
            item {
                TcHelpText("Building needs a 64-bit phone.")
            }
        } else {
            when (val current = state) {
                ToolchainState.NotStarted -> {
                    item {
                        TcHelpText(
                            "To build Android apps on this phone, CloseCode needs to download " +
                                "its build tools once. After that, building works without " +
                                "internet.",
                        )
                    }
                    if (partialBytes > 0) {
                        item {
                            TcHelpText(
                                "Your last download was paused. It continues from " +
                                    "${humanSize(partialBytes)} already on the phone.",
                            )
                        }
                    }
                    item {
                        TcGroupCard {
                            TcFactRow("Download size", humanSize(toolchain.totalBytes))
                            if (partialBytes > 0) {
                                TcFactRow("Already downloaded", humanSize(partialBytes))
                            }
                            TcFactRow("Free space needed", "1.5 GB")
                            TcFactRow("Free space now", humanSize(freeBytes), danger = tooLow)
                        }
                    }
                    item {
                        TcGroupCard {
                            TcToolRow(
                                icon = "down",
                                tile = TcTile.Blue,
                                title = "Use mobile data",
                                subtitle = "Off: downloads wait for Wi-Fi",
                                onClick = {
                                    val next = !allowMobile
                                    allowMobile = next
                                    store.setMobileAllowed(next)
                                },
                                showDivider = false,
                            ) {
                                Switch(
                                    checked = allowMobile,
                                    onCheckedChange = { checked ->
                                        allowMobile = checked
                                        store.setMobileAllowed(checked)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = c.accent,
                                        checkedThumbColor = c.onAccent,
                                        uncheckedTrackColor = c.track,
                                        uncheckedThumbColor = c.muted,
                                        uncheckedBorderColor = Color.Transparent,
                                        checkedBorderColor = Color.Transparent,
                                    ),
                                )
                            }
                        }
                    }
                    if (store.needsUpdate()) {
                        item { TcHelpText("Build tools need an update.") }
                    }
                    item {
                        TcButton(
                            text = if (store.needsUpdate()) {
                                "Update build tools"
                            } else if (partialBytes > 0) {
                                "Continue download"
                            } else {
                                "Download build tools"
                            },
                            onClick = { startDownload() },
                            primary = true,
                            enabled = !tooLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp),
                        )
                    }
                    if (tooLow) {
                        item {
                            Text(
                                text = "Not enough storage. You need 1.5 GB free. Free up " +
                                    "space and try again.",
                                color = c.danger,
                                fontSize = 12.sp,
                                fontFamily = Sans,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                is ToolchainState.Downloading -> {
                    item { DownloadLine(current) }
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TcButton(
                                text = "Pause",
                                onClick = {
                                    ToolchainDownloadService.send(
                                        context,
                                        ToolchainDownloadService.ACTION_PAUSE,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            )
                            TcButton(
                                text = "Cancel",
                                onClick = {
                                    ToolchainDownloadService.send(
                                        context,
                                        ToolchainDownloadService.ACTION_CANCEL,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                ToolchainState.WaitingForWifi -> {
                    item { TcHelpText("Waiting for Wi-Fi.") }
                    item {
                        TcButton(
                            text = "Use mobile data",
                            onClick = {
                                allowMobile = true
                                store.setMobileAllowed(true)
                            },
                            primary = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp),
                        )
                    }
                }

                is ToolchainState.Verifying, ToolchainState.Checking -> {
                    item { TcHelpText("Checking files…") }
                }

                is ToolchainState.Unpacking -> {
                    item { TcHelpText("Unpacking ${current.label}…") }
                }

                ToolchainState.Ready -> {
                    item {
                        TcGroupCard {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CcIcon("check", c.green, 20.dp)
                                Text(
                                    text = "Build tools are ready.",
                                    color = c.green,
                                    fontSize = 14.sp,
                                    fontFamily = Sans,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    item {
                        TcGroupCard {
                            TcFactRow("Version", "Kotlin ${toolchain.kotlin}")
                            TcFactRow("Size on phone", humanSize(store.sizeOnPhone()))
                        }
                    }
                    item {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TcButton(
                                text = "Check files",
                                onClick = {
                                    scope.launch {
                                        val bad = store.verifyAll()
                                        message = if (bad.isEmpty()) {
                                            "All files check out."
                                        } else {
                                            "Some files were damaged. Downloading them again…"
                                        }
                                        if (bad.isNotEmpty()) startDownload()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TcButton(
                                text = "Check for updates",
                                onClick = {
                                    scope.launch {
                                        val outdated = store.needsUpdate()
                                        message = if (outdated) {
                                            "A newer set of build tools is ready. Downloading it…"
                                        } else {
                                            "You have the latest build tools."
                                        }
                                        if (outdated) startDownload()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Delete build tools",
                                color = c.danger,
                                fontSize = 13.sp,
                                fontFamily = Sans,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable { confirmDelete = true }
                                    .padding(vertical = 10.dp),
                            )
                        }
                    }
                }

                is ToolchainState.Failed -> {
                    item {
                        Text(
                            text = current.message,
                            color = c.danger,
                            fontSize = 13.sp,
                            fontFamily = Sans,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
                        )
                    }
                    item {
                        TcButton(
                            text = "Try again",
                            onClick = { startDownload() },
                            primary = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp),
                        )
                    }
                }
            }

            message?.let { line ->
                item { TcHelpText(line) }
            }

            item { TcSectionLabel("Licenses") }
            item {
                TcHelpText(
                    toolchain.files
                        .filter {
                            it.id == "kotlin-compiler" || it.id == "ecj" || it.id == "r8" ||
                                it.id == "kotlin-stdlib" || it.id == "android-jar"
                        }
                        .joinToString(" · ") { "${it.id} ${it.version} (${it.license})" } +
                        ". aapt2 ${toolchain.aapt2.version}: ${toolchain.aapt2.license}. " +
                        "The debug signing key never leaves this phone; apksig is part of " +
                        "the app.",
                )
            }
        }
    }

    if (confirmDelete) {
        CcPopup(
            title = "Delete build tools?",
            subtitle = "You can download them again.",
            onDismiss = { confirmDelete = false },
            actions = {
                CcPopupButton("Cancel", onClick = { confirmDelete = false })
                CcPopupButton(
                    "Delete",
                    style = PopupButtonStyle.Danger,
                ) {
                    confirmDelete = false
                    message = if (ToolchainHolder.deleteEverything(context)) {
                        "Build tools deleted."
                    } else {
                        "Could not delete the build tools."
                    }
                }
            },
        ) {}
    }
}

/** The progress bar and the exact line: "Downloading 3 of 14 · 120 MB of 260 MB". */
@Composable
private fun DownloadLine(current: ToolchainState.Downloading) {
    val c = LocalPageColors.current.mock
    val doneMb = current.doneBytes / 1_048_576
    val totalMb = current.totalBytes / 1_048_576
    Text(
        text = "Downloading ${current.index} of ${current.count} · $doneMb MB of $totalMb MB",
        color = c.text,
        fontSize = 13.sp,
        fontFamily = Sans,
        modifier = Modifier.padding(horizontal = 22.dp),
    )
    Spacer(Modifier.height(8.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp)
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(c.field),
    ) {
        Box(
            Modifier
                .fillMaxWidth(
                    (if (current.totalBytes > 0) {
                        current.doneBytes.toFloat() / current.totalBytes
                    } else {
                        0f
                    }).coerceIn(0f, 1f),
                )
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(c.accent),
        )
    }
    current.note?.let { note ->
        Spacer(Modifier.height(8.dp))
        Text(
            text = note,
            color = c.muted,
            fontSize = 12.sp,
            fontFamily = Sans,
            modifier = Modifier.padding(horizontal = 22.dp),
        )
    }
}

/** One `label … value` line inside a [TcGroupCard]. */
@Composable
private fun TcFactRow(label: String, value: String, danger: Boolean = false) {
    val c = LocalPageColors.current.mock
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = c.muted, fontSize = 13.sp, fontFamily = Sans)
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            color = if (danger) c.danger else c.text,
            fontSize = 13.sp,
            fontFamily = Sans,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
