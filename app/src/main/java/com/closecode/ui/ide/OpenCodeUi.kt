package com.closecode.ui.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Shared OpenCode visibility so the bubble, the activity and picture-in-picture agree. */
internal object OpenCodeUi {
    var visible by mutableStateOf(false)
    var floating by mutableStateOf(false)
    var inPip by mutableStateOf(false)
}
