package com.closecode.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

/**
 * Optional input bridge. The service only exists after the user enables CloseCode in
 * Android's accessibility settings; until then the bridge answers "needsAccessibility"
 * instead of pretending a tap happened. Gestures are real dispatchGesture calls.
 */
class CloseCodeAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastPackage: String? = null

    @Volatile
    private var lastActivity: String? = null

    override fun onServiceConnected() {
        instance = this
        super.onServiceConnected()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString()?.takeIf { it.isNotBlank() }
        if (packageName != null) lastPackage = packageName
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.className?.toString()?.takeIf { it.isNotBlank() }?.let { lastActivity = it }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    suspend fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return gesture(path, 0)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        return gesture(path, duration)
    }

    fun text(value: String): Boolean {
        val roots = inputRoots()
        for (root in roots) {
            val focused = runCatching {
                root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            }.getOrNull()
            if (focused != null && setText(focused, value)) return true
        }
        for (root in roots) {
            val focusedEditable = findEditable(root, focusedOnly = true)
            if (focusedEditable != null && setText(focusedEditable, value)) return true
        }
        for (root in roots) {
            val editable = findOnlyEditable(root) ?: continue
            if (setText(editable, value)) return true
        }
        return false
    }

    fun key(name: String): Boolean {
        val action = when (name.lowercase(Locale.US)) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "recent" -> GLOBAL_ACTION_RECENTS
            "notifications", "notification" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick", "settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "enter", "ime-enter", "done", "go", "search" -> return imeEnter()
            else -> return false
        }
        return performGlobalAction(action)
    }

    /**
     * Takes one frame through the accessibility service. Android 11 gives this path the
     * screenshot capability without the MediaProjection consent dialog, so a session of
     * repeated screenshots never asks the user again. Secure windows refuse, which is why
     * the caller keeps the projection fallback.
     */
    suspend fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val answer = CompletableDeferred<Bitmap?>()
        val callback = @Suppress("NewApi") object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val bitmap = runCatching {
                    val hardware = result.hardwareBuffer
                    try {
                        Bitmap.wrapHardwareBuffer(hardware, result.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                    } finally {
                        hardware.close()
                    }
                }.getOrNull()
                answer.complete(bitmap)
            }

            override fun onFailure(errorCode: Int) {
                answer.complete(null)
            }
        }
        val started = @Suppress("NewApi") runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, callback)
        }.isSuccess
        if (!started) return null
        return runCatching { withTimeout(5_000) { answer.await() } }.getOrNull()
    }

    fun snapshot(limit: Int = 500): UiSnapshot {
        val max = limit.coerceIn(1, 2_000)
        val root = activeRoot()
            ?: return UiSnapshot(lastPackage.orEmpty(), lastActivity, 0, 0, emptyList(), false)
        val nodes = ArrayList<UiNode>(max)
        val truncated = collect(root, 0, max, nodes)
        val metrics = resources.displayMetrics
        return UiSnapshot(
            packageName = root.packageName?.toString() ?: lastPackage.orEmpty(),
            activity = lastActivity,
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            nodes = nodes,
            truncated = truncated,
        )
    }

    fun find(selector: UiSelector): AccessibilityNodeInfo? {
        val root = activeRoot() ?: return null
        var seen = 0
        var found: AccessibilityNodeInfo? = null
        fun visit(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (selector.matches(toNode(node, depth))) {
                if (seen == selector.index.coerceAtLeast(0)) {
                    found = node
                    return true
                }
                seen++
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                if (visit(child, depth + 1)) return true
            }
            return false
        }
        visit(root, 0)
        return found
    }

    suspend fun tap(selector: UiSelector): Boolean {
        val node = find(selector) ?: return false
        return tap(node)
    }

    suspend fun tap(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return false
        return tap(bounds.exactCenterX(), bounds.exactCenterY())
    }

    suspend fun longPress(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return gesture(path, 650)
    }

    suspend fun scroll(direction: String, selector: UiSelector? = null): Boolean {
        val node = selector?.let { find(it) } ?: findScrollable(activeRoot())
            ?: return false
        val dir = direction.lowercase(Locale.US)
        val forward = dir == "down" || dir == "forward" || dir == "right"
        val horizontal = dir == "left" || dir == "right"
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        if (node.performAction(action)) return true
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return false
        if (horizontal) {
            val y = bounds.exactCenterY()
            val startX = bounds.left + bounds.width() * if (forward) 0.8f else 0.2f
            val endX = bounds.left + bounds.width() * if (forward) 0.2f else 0.8f
            return swipe(startX, y, endX, y, 350)
        }
        val x = bounds.exactCenterX()
        val startY = bounds.top + bounds.height() * if (forward) 0.8f else 0.2f
        val endY = bounds.top + bounds.height() * if (forward) 0.2f else 0.8f
        return swipe(x, startY, x, endY, 350)
    }

    fun foregroundPackage(): String? =
        activeRoot()?.packageName?.toString()?.takeIf { it.isNotBlank() }
            ?: lastPackage?.takeIf { it.isNotBlank() }

    fun describe(node: AccessibilityNodeInfo): UiNode = toNode(node, 0)

    private fun collect(
        node: AccessibilityNodeInfo,
        depth: Int,
        limit: Int,
        output: MutableList<UiNode>,
    ): Boolean {
        if (output.size >= limit) return true
        output.add(toNode(node, depth))
        if (output.size >= limit) return true
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            if (collect(child, depth + 1, limit, output)) return true
        }
        return false
    }

    private fun toNode(node: AccessibilityNodeInfo, depth: Int): UiNode {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val password = node.isPassword
        return UiNode(
            text = if (password) null else node.text?.toString()?.take(500),
            description = if (password) null else node.contentDescription?.toString()?.take(500),
            id = node.viewIdResourceName,
            className = node.className?.toString(),
            bounds = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom),
            clickable = node.isClickable,
            enabled = node.isEnabled,
            focused = node.isFocused,
            scrollable = node.isScrollable,
            visible = node.isVisibleToUser,
            password = password,
            depth = depth,
        )
    }

    /**
     * The topmost usable window. A dialog, keyboard or permission sheet can sit above the
     * app's main window while `rootInActiveWindow` still points at the app, so navigation
     * used to miss the dialog the agent was trying to tap.
     */
    private fun activeRoot(): AccessibilityNodeInfo? {
        val candidates = runCatching {
            windows.orEmpty().filter {
                it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD
            }
        }.getOrDefault(emptyList())
        val fromWindows = (candidates.firstOrNull { it.isActive }
            ?: candidates.firstOrNull { it.root != null })?.root
        return fromWindows ?: rootInActiveWindow
    }

    /**
     * Input focus lives in the app window, not in the IME window that is also active while a
     * keyboard is showing. Prefer app/dialog windows and only fall back to rootInActiveWindow.
     */
    private fun inputRoots(): List<AccessibilityNodeInfo> {
        val roots = runCatching {
            windows.orEmpty()
                .filter { it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                .sortedByDescending { if (it.isActive) 1 else 0 }
                .mapNotNull { it.root }
        }.getOrDefault(emptyList())
        return roots.ifEmpty { listOfNotNull(rootInActiveWindow) }
    }

    private fun setText(node: AccessibilityNodeInfo, value: String): Boolean {
        if (!node.isFocused) runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val arguments = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                value,
            )
        }
        if (runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
            }.getOrDefault(false)
        ) {
            return true
        }
        return paste(node, value)
    }

    /**
     * Chrome's WebView fields often expose a node but reject ACTION_SET_TEXT. The standard
     * fallback is to put the text on the clipboard and ask the focused node to paste. Android
     * blocks clipboard writes for background apps, so only paste when the write actually
     * round-trips; otherwise leave the original text alone and report failure.
     */
    private fun paste(node: AccessibilityNodeInfo, value: String): Boolean {
        val manager = getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("CloseCode", value)
        if (runCatching { manager.setPrimaryClip(clip) }.isFailure) return false
        val readBack = runCatching {
            manager.primaryClip?.getItemAt(0)?.text?.toString()
        }.getOrNull()
        if (readBack != value) return false
        if (!node.isFocused) runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val length = node.text?.length ?: 0
        if (length > 0) {
            val selection = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length)
            }
            runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
            }
        }
        return runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    private fun imeEnter(): Boolean {
        for (root in inputRoots()) {
            val node = runCatching {
                root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            }.getOrNull() ?: continue
            if (!node.isFocused) {
                runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                runCatching {
                    node.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id,
                    )
                }.getOrDefault(false)
            ) {
                return true
            }
        }
        return false
    }

    private fun findEditable(
        node: AccessibilityNodeInfo?,
        focusedOnly: Boolean,
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (looksEditable(node) && node.isVisibleToUser && (!focusedOnly || node.isFocused)) {
            return node
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findEditable(child, focusedOnly)
            if (found != null) return found
        }
        return null
    }

    private fun findOnlyEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val found = ArrayList<AccessibilityNodeInfo>(2)
        fun visit(node: AccessibilityNodeInfo) {
            if (found.size >= 2) return
            if (looksEditable(node) && node.isVisibleToUser) found.add(node)
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                visit(child)
                if (found.size >= 2) return
            }
        }
        visit(root)
        return found.singleOrNull()
    }

    private fun looksEditable(node: AccessibilityNodeInfo): Boolean =
        node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable && node.isVisibleToUser) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findScrollable(child)
            if (found != null) return found
        }
        return null
    }

    private suspend fun gesture(path: Path, duration: Long): Boolean {
        val answer = CompletableDeferred<Boolean>()
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration.coerceAtLeast(1)))
            .build()
        val started = dispatchGesture(
            description,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    answer.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    answer.complete(false)
                }
            },
            null,
        )
        if (!started) return false
        return runCatching { withTimeout(5_000) { answer.await() } }.getOrDefault(false)
    }

    companion object {
        @Volatile
        private var instance: CloseCodeAccessibilityService? = null

        fun current(): CloseCodeAccessibilityService? = instance

        fun connected(): Boolean = instance != null
    }
}
