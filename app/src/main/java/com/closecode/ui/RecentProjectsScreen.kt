package com.closecode.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closecode.ui.components.ArrowGlyph
import com.closecode.ui.model.RecentProject
import com.closecode.ui.model.relativeTime
import com.closecode.ui.theme.LocalPageColors
import com.closecode.ui.theme.Sans

@Composable
fun RecentProjectsScreen(
    projects: List<RecentProject>,
    onOpen: (RecentProject) -> Unit,
    onDelete: (RecentProject) -> Unit,
    onRename: (RecentProject, String) -> String?,
    onBack: () -> Unit,
) {
    val c = LocalPageColors.current
    var pendingDelete by remember { mutableStateOf<RecentProject?>(null) }
    var pendingRename by remember { mutableStateOf<RecentProject?>(null) }
    var actionTarget by remember { mutableStateOf<RecentProject?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.mock.page)
            .statusBarsPadding()
    ) {
        com.closecode.ui.components.DesignPageHeader(
            title = "Projects",
            subtitle = when (projects.size) {
                0 -> "Nothing here yet"
                1 -> "1 project on this device"
                else -> "${projects.size} projects on this device"
            },
            onBack = onBack,
        )

        if (projects.isEmpty()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = 60.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Projects you create will show up here.",
                    color = c.mock.muted,
                    fontSize = 14.sp,
                    fontFamily = Sans,
                )
            }
        } else {
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 24.dp),
            ) {
                items(projects, key = { it.id }) { project ->
                    RecentRow(
                        project = project,
                        onClick = { onOpen(project) },
                        onLongPress = { actionTarget = project },
                    )
                }
            }
        }
    }

    val actions = actionTarget
    if (actions != null) {
        com.closecode.ui.settings.CcPopup(
            title = actions.name,
            subtitle = "Rename this project, or delete it and everything in its folder.",
            onDismiss = { actionTarget = null },
            actions = {
                com.closecode.ui.settings.CcPopupButton(
                    "Rename",
                    com.closecode.ui.settings.PopupButtonStyle.Filled,
                ) {
                    actionTarget = null
                    pendingRename = actions
                }
                com.closecode.ui.settings.CcPopupButton(
                    "Delete",
                    com.closecode.ui.settings.PopupButtonStyle.Danger,
                ) {
                    actionTarget = null
                    pendingDelete = actions
                }
                com.closecode.ui.settings.CcPopupButton(
                    "Cancel",
                    onClick = { actionTarget = null },
                )
            },
        ) {}
    }

    val renameTarget = pendingRename
    var renameText by remember(renameTarget) {
        mutableStateOf<String>(renameTarget?.name.orEmpty())
    }
    var renameError by remember(renameTarget) { mutableStateOf<String?>(null) }
    if (renameTarget != null) {
        com.closecode.ui.settings.CcPopup(
            title = "Rename project",
            onDismiss = { pendingRename = null },
            actions = {
                com.closecode.ui.settings.CcPopupButton(
                    "Cancel",
                    onClick = { pendingRename = null },
                )
                com.closecode.ui.settings.CcPopupButton(
                    "Rename",
                    com.closecode.ui.settings.PopupButtonStyle.Filled,
                    enabled = renameText.isNotBlank(),
                ) {
                    val error = onRename(renameTarget, renameText)
                    if (error == null) {
                        pendingRename = null
                    } else {
                        renameError = error
                    }
                }
            },
        ) {
            androidx.compose.foundation.text.BasicTextField(
                value = renameText,
                onValueChange = {
                    renameText = it
                    renameError = null
                },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = c.mock.text,
                    fontSize = 14.sp,
                    fontFamily = Sans,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.mock.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.mock.field)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
            renameError?.let { message ->
                Text(
                    text = message,
                    color = c.mock.danger,
                    fontSize = 12.sp,
                    fontFamily = Sans,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }

    val target = pendingDelete
    if (target != null) {
        com.closecode.ui.settings.CcConfirmPopup(
            title = "Delete ${target.name}?",
            message = "This removes the project folder and everything in it. It cannot be undone.",
            confirmText = "Delete",
            destructive = true,
            onConfirm = {
                onDelete(target)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecentRow(
    project: RecentProject,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val c = LocalPageColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(c.mock.card)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.closecode.ui.components.DesignAvatar(
            label = project.name.firstOrNull()?.uppercase() ?: "?",
            size = 44.dp,
            background = c.mock.accent,
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 13.dp)
        ) {
            Text(
                text = project.name,
                color = c.mock.text,
                fontSize = 15.sp,
                fontFamily = Sans,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${project.templateName} · ${relativeTime(project.lastOpened)}",
                color = c.mock.muted,
                fontSize = 12.sp,
                fontFamily = Sans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        com.closecode.ui.components.DesignChevron()
    }
}
