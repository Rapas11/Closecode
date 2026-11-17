package com.closecode.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closecode.ui.components.ConfigForm
import com.closecode.ui.components.SegmentedTabs
import com.closecode.ui.components.TemplateCard
import com.closecode.ui.ide.CcIcon
import com.closecode.ui.ide.CcIcons
import com.closecode.ui.model.ProjectConfig
import com.closecode.ui.model.defaultPackageName
import com.closecode.ui.model.SelectedTemplate
import com.closecode.ui.model.TemplateTab
import com.closecode.ui.model.Templates
import com.closecode.ui.theme.LocalPageColors
import com.closecode.ui.theme.Sans
import kotlinx.coroutines.launch

private enum class Step { Pick, Config }

private val PackageName = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

private fun isValidPackageName(value: String): Boolean = PackageName.matches(value)

@Composable
fun StartProjectSheet(
    onDismiss: () -> Unit,
    /** Every package name in use, and the project that holds it. The whole name is
     *  compared — a fragment would match every package that starts with `com`. */
    packagesInUse: Map<String, String> = emptyMap(),
    onCreate: suspend (name: String, selection: SelectedTemplate, config: ProjectConfig) -> String?,
) {
    val c = LocalPageColors.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var creating by rememberSaveable { mutableStateOf(false) }
    var step by rememberSaveable { mutableStateOf(Step.Pick.name) }
    // True once the user writes a package name themselves.
    var packageEdited by rememberSaveable { mutableStateOf(false) }
    var selectedIndex by rememberSaveable { mutableStateOf(0) }
    var selectedTab by rememberSaveable { mutableStateOf(TemplateTab.Web.name) }
    var pickTab by rememberSaveable { mutableStateOf(TemplateTab.Web.name) }
    var name by rememberSaveable { mutableStateOf("") }
    var configEncoded by rememberSaveable {
        mutableStateOf(ProjectConfig(packageName = "").encode())
    }
    var createError by rememberSaveable { mutableStateOf<String?>(null) }

    val currentStep = Step.valueOf(step)
    // The package name the project name suggests, shown while the user writes the name.
    val suggestedPackage = remember(name, packageEdited) {
        if (packageEdited || name.isBlank()) "" else defaultPackageName(name)
    }
    val config = ProjectConfig.decode(configEncoded)

    val selected = if (selectedIndex >= 0 && selectedTab.isNotEmpty()) {
        SelectedTemplate(TemplateTab.valueOf(selectedTab), selectedIndex)
    } else {
        null
    }
    val selectedTemplateName = selected?.let { choice ->
        Templates[choice.tab].orEmpty().getOrNull(choice.index)?.name.orEmpty()
    }
    // A website has no package, so it never shows one and never reserves one.
    val appProject = selected?.tab != TemplateTab.Web
    val pickTabEnum = TemplateTab.valueOf(pickTab)
    val templates = Templates[pickTabEnum].orEmpty().mapIndexed { index, template ->
        Triple(pickTabEnum, index, template)
    }

    fun dismiss() {
        focusManager.clearFocus(force = true)
        onDismiss()
    }

    fun goBack() {
        focusManager.clearFocus(force = true)
        if (currentStep == Step.Config) {
            step = Step.Pick.name
        } else {
            onDismiss()
        }
    }

    fun goToOptions() {
        if (selected == null || name.isBlank()) return
        // The project-name field is focused and the keyboard is open. Clear both before
        // swapping to the full-screen options layout; carrying the IME through that
        // transition is what froze the main thread.
        focusManager.clearFocus(force = true)
        createError = null
        step = Step.Config.name
    }

    fun createNow() {
        if (creating) return
        val selection = selected ?: return
        val templateName = Templates[selection.tab].orEmpty().getOrNull(selection.index)?.name
        val finalName = name.trim()
        if (finalName.isEmpty()) {
            // A project without a name would be named after its template, and the name is
            // what the user recognises it by.
            createError = "Give the project a name first."
            return
        }
        // The package is typed, or left empty for the app to derive one from the folder name.
        val packageName = config.packageName.trim()
        val holder = if (appProject && packageName.isNotEmpty()) {
            packagesInUse[com.closecode.ui.project.ProjectIdentity.packageKey(packageName)]
        } else {
            null
        }
        val problem = when {
            appProject && packageName.isNotEmpty() && !isValidPackageName(packageName) ->
                "Use a package name like com.yourname.app — letters, numbers, dots and underscores."
            holder != null ->
                "That package name is already used by \"$holder\". Pick a unique one."
            else -> null
        }
        if (problem != null) {
            createError = problem
            step = Step.Config.name
            return
        }
        // Scaffolding writes files and touches the project registry. That must never run on
        // the main thread, or the keyboard freezes and Android shows "isn't responding".
        scope.launch {
            creating = true
            try {
                createError = onCreate(
                    finalName,
                    selection,
                    config.copy(packageName = packageName),
                )
            } finally {
                creating = false
            }
        }
    }

    BackHandler(onBack = ::goBack)

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(c.mock.scrim)
                .clickable(onClick = ::dismiss),
        )
        // Options is a dedicated screen, not a taller sheet: it has the whole page, its
        // own header and no grab handle. Picking a template stays a bottom sheet.
        val fullScreen = currentStep == Step.Config
        val panelModifier = if (fullScreen) {
            Modifier
                .fillMaxSize()
                .background(c.mock.page)
                .statusBarsPadding()
        } else {
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(top = 90.dp)
                .background(c.mock.panel)
        }
        // The full-screen options page relies on adjustResize; adding imePadding there
        // double-counts the keyboard and can make the layout loop while the IME animates.
        val insetsModifier = if (fullScreen) {
            Modifier
        } else {
            Modifier
                .navigationBarsPadding()
                .imePadding()
        }
        Column(
            panelModifier
                .clip(
                    if (fullScreen) RoundedCornerShape(0.dp)
                    else RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {}
                .then(insetsModifier),
        ) {
            if (!fullScreen) {
                Box(
                    Modifier
                        .padding(top = 10.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(width = 40.dp, height = 5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(c.mock.toggleOff),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 16.dp, top = 14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (currentStep == Step.Pick) "Start a project" else "Project options",
                        color = c.mock.text,
                        fontSize = 22.sp,
                        fontFamily = Sans,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 27.sp,
                    )
                    Text(
                        text = if (currentStep == Step.Pick) {
                            "Pick a template. You can change anything later."
                        } else {
                            "Package name, SDK and app details."
                        },
                        color = c.mock.muted,
                        fontSize = 13.sp,
                        fontFamily = Sans,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = ::dismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    CcIcon(CcIcons.Close, c.mock.text2, 22.dp)
                }
            }

            key(currentStep) {
                if (currentStep == Step.Pick) {
                    SegmentedTabs(
                        tab = pickTabEnum,
                        onSelect = {
                            pickTab = it.name
                            selectedTab = it.name
                            selectedIndex = 0
                            createError = null
                        },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp),
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(
                            items = templates,
                            key = { "${it.first.name}:${it.second}" },
                        ) { entry ->
                            TemplateCard(
                                template = entry.third,
                                selected = selected?.tab == entry.first && selected.index == entry.second,
                                tab = entry.first,
                                onClick = {
                                    selectedTab = entry.first.name
                                    selectedIndex = entry.second
                                    createError = null
                                },
                            )
                        }
                    }
                } else {
                    ConfigForm(
                        config = config,
                        onConfigChange = {
                            if (it.packageName != config.packageName) packageEdited = true
                            configEncoded = it.encode()
                            createError = null
                        },
                        webProject = selected?.tab == TemplateTab.Web,
                        packageError = createError?.takeIf {
                            it.contains("package", ignoreCase = true)
                        },
                        packageHint = suggestedPackage.ifEmpty { null },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
            ) {
                createError?.let {
                    Text(
                        text = it,
                        color = c.mock.danger,
                        fontSize = 12.5.sp,
                        fontFamily = Sans,
                        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (currentStep == Step.Pick) {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(50.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(c.mock.rail)
                                .border(1.dp, c.mock.border, RoundedCornerShape(15.dp))
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (name.isEmpty()) {
                                Text(
                                    text = "Project name",
                                    color = c.mock.muted,
                                    fontSize = 14.5.sp,
                                    fontFamily = Sans,
                                )
                            }
                            BasicTextField(
                                value = name,
                                onValueChange = {
                                    name = it
                                    createError = null
                                },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(
                                    color = c.mock.text,
                                    fontSize = 14.5.sp,
                                    fontFamily = Sans,
                                ),
                                cursorBrush = SolidColor(c.mock.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(50.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(c.mock.field)
                                .clickable { goBack() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Back",
                                color = c.mock.text,
                                fontSize = 14.5.sp,
                                fontFamily = Sans,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    val canCreate = selected != null && name.isNotBlank() && !creating
                    Row(
                        Modifier
                            .width(170.dp)
                            .height(50.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(if (canCreate) c.mock.accent else c.mock.field)
                            .clickable(enabled = canCreate) {
                                // The first step leads to the options screen; the second
                                // one makes the project.
                                if (currentStep == Step.Pick) goToOptions() else createNow()
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (creating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(17.dp),
                                color = c.mock.onAccent,
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(7.dp))
                        }
                        Text(
                            // The button says what it will make, so a template is never
                            // chosen by accident.
                            text = if (creating) {
                                "Creating…"
                            } else if (currentStep == Step.Pick) {
                                if (selectedTemplateName.orEmpty().isBlank()) {
                                    "Project options"
                                } else {
                                    "Options · $selectedTemplateName"
                                }
                            } else {
                                "Create project"
                            },
                            color = if (canCreate) c.mock.onAccent else c.mock.muted,
                            fontSize = 14.5.sp,
                            fontFamily = Sans,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!creating) {
                            Spacer(Modifier.width(6.dp))
                            CcIcon(
                                CcIcons.ChevronRight,
                                if (selected != null) c.mock.onAccent else c.mock.faint,
                                15.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}
