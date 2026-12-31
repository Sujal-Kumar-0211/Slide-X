package com.slidex.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.slidex.android.engine.AndroidUiTreeExtractor
import com.slidex.core.model.ScreenSnapshot
import com.slidex.core.safety.PaymentBlockPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Hardened AccessibilityService for Slide-X:
 * - Active foreground app window fallback (ignores our own overlay windows!)
 * - Timeout-guarded tap, double-tap, long-press, and swipe gestures
 * - Direct ACTION_SET_TEXT + IME Enter + API 26+ EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY lookup
 * - Throttled JPEG screenshot capture (API 30+) with clean executor shutdown in onDestroy()
 */
class SlideXAccessibilityService : AccessibilityService() {

    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private val screenshotMutex = Mutex()
    @Volatile
    private var lastScreenshotAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        SlideXForegroundService.instance?.onAccessibilityConnected()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Ensure cursor and HUD stay attached/upgraded across Settings and app window transitions.
        SlideXForegroundService.instance?.ensureOverlaysVisibleIfNeeded()
    }

    override fun onInterrupt() {
        // Cooperative cancellation is handled by SlideXForegroundService.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        SlideXForegroundService.instance?.onAccessibilityDetached()
        _connected.value = false
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        SlideXForegroundService.instance?.onAccessibilityDetached()
        _connected.value = false
        if (instance === this) instance = null
        screenshotExecutor.shutdownNow()
        super.onDestroy()
    }

    fun getScreenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    private fun resolveActiveAppRoot(ownPackage: String): AccessibilityNodeInfo? {
        val direct = try { rootInActiveWindow } catch (_: Exception) { null }
        val directPkg = try { direct?.packageName?.toString() } catch (_: Exception) { null }
        val directType = try { direct?.window?.type } catch (_: Exception) { null }
        if (direct != null &&
            directPkg != ownPackage &&
            (directType == null || directType == AccessibilityWindowInfo.TYPE_APPLICATION)
        ) {
            return direct
        }
        // Fallback: find active/focused or highest-layer visible application window excluding our own overlay
        val allWindows = try { windows } catch (_: Exception) { emptyList() }
        val candidate = allWindows
            .mapNotNull { win ->
                val winType = try { win.type } catch (_: Exception) { return@mapNotNull null }
                if (winType != AccessibilityWindowInfo.TYPE_APPLICATION) return@mapNotNull null
                val root = try { win.root } catch (_: Exception) { return@mapNotNull null } ?: return@mapNotNull null
                val pkg = try { root.packageName?.toString() } catch (_: Exception) { return@mapNotNull null }
                if (pkg == ownPackage) return@mapNotNull null
                val layer = try { win.layer } catch (_: Exception) { 0 }
                val activeBoost = try { if (win.isActive || win.isFocused) 10_000 else 0 } catch (_: Exception) { 0 }
                root to (activeBoost + layer)
            }
            .maxByOrNull { it.second }
        return candidate?.first ?: direct
    }

    fun getActivePackageName(ownPackage: String): String {
        return try {
            resolveActiveAppRoot(ownPackage)?.packageName?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun captureUiSnapshot(ownPackage: String, maskSensitiveFields: Boolean = true): ScreenSnapshot? {
        val (w, h) = getScreenDimensions()
        val root = resolveActiveAppRoot(ownPackage) ?: return null
        return AndroidUiTreeExtractor.capture(root, w, h, ownPackage, maskSensitiveFields)
    }

    suspend fun captureScreenshotBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return screenshotMutex.withLock {
            val waitMs = 200L - (System.currentTimeMillis() - lastScreenshotAtMs)
            if (waitMs > 0L) {
                delay(waitMs.coerceAtMost(200L))
            }
            val activePkg = getActivePackageName(packageName)
            if (PaymentBlockPolicy.isBlockedPackage(activePkg)) return@withLock null

            val first = takeScreenshotOnce()
            if (first.first != null) return@withLock first.first
            if (first.second == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                delay(320L)
                val recheckPkg = getActivePackageName(packageName)
                if (PaymentBlockPolicy.isBlockedPackage(recheckPkg)) return@withLock null
                return@withLock takeScreenshotOnce().first
            }
            null
        }
    }

    private suspend fun takeScreenshotOnce(): Pair<String?, Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null to -1
        val deferred = CompletableDeferred<Pair<String?, Int>>()
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val base64 = try {
                            var hw: Bitmap? = null
                            var sw: Bitmap? = null
                            var scaled: Bitmap? = null
                            try {
                                hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                                if (hw == null) null else {
                                    val swBmp = hw.copy(Bitmap.Config.ARGB_8888, false)
                                    sw = swBmp
                                    if (swBmp == null) null else {
                                        val targetW = 480
                                        val scale = (targetW.toFloat() / swBmp.width.coerceAtLeast(1)).coerceAtMost(1f)
                                        val targetBmp = if (scale < 1f) {
                                            val nw = (swBmp.width * scale).toInt().coerceAtLeast(1)
                                            val nh = (swBmp.height * scale).toInt().coerceAtLeast(1)
                                            Bitmap.createScaledBitmap(swBmp, nw, nh, true)
                                        } else {
                                            swBmp
                                        }
                                        scaled = targetBmp
                                        val out = ByteArrayOutputStream(24_576)
                                        targetBmp.compress(Bitmap.CompressFormat.JPEG, 50, out)
                                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                                    }
                                }
                            } finally {
                                try { screenshot.hardwareBuffer.close() } catch (_: Exception) {}
                                if (scaled != null && scaled !== sw) scaled.recycle()
                                sw?.recycle()
                                hw?.recycle()
                            }
                        } catch (_: Exception) {
                            null
                        }
                        if (base64 != null) {
                            lastScreenshotAtMs = System.currentTimeMillis()
                        }
                        deferred.complete(base64 to 0)
                    }

                    override fun onFailure(errorCode: Int) {
                        deferred.complete(null to errorCode)
                    }
                }
            )
        } catch (_: Exception) {
            deferred.complete(null to -1)
        }
        return withTimeoutOrNull(2_200L) { deferred.await() } ?: (null to -1)
    }

    private fun clampPoint(x: Float, y: Float): Pair<Float, Float> {
        val (w, h) = getScreenDimensions()
        val cx = x.coerceIn(1f, (w - 1).coerceAtLeast(1).toFloat())
        val cy = y.coerceIn(1f, (h - 1).coerceAtLeast(1).toFloat())
        return cx to cy
    }

    suspend fun dispatchTap(x: Float, y: Float): Boolean {
        val (cx, cy) = clampPoint(x, y)
        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 48L)
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun dispatchDoubleTap(x: Float, y: Float): Boolean {
        val (cx, cy) = clampPoint(x, y)
        val p1 = Path().apply { moveTo(cx, cy) }
        val p2 = Path().apply { moveTo(cx, cy) }
        val s1 = GestureDescription.StrokeDescription(p1, 0L, 42L)
        val s2 = GestureDescription.StrokeDescription(p2, 110L, 42L)
        return dispatchGestureSuspend(
            GestureDescription.Builder().addStroke(s1).addStroke(s2).build()
        )
    }

    suspend fun dispatchLongPress(x: Float, y: Float): Boolean {
        val (cx, cy) = clampPoint(x, y)
        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 560L)
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val (cx1, cy1) = clampPoint(x1, y1)
        val (cx2, cy2) = clampPoint(x2, y2)
        val path = Path().apply {
            moveTo(cx1, cy1)
            lineTo(cx2, cy2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 900L))
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun performGlobal(globalCode: Int): Boolean {
        return try { performGlobalAction(globalCode) } catch (_: Exception) { false }
    }

    fun findEditableNode(
        ownPackage: String,
        preferredX: Int? = null,
        preferredY: Int? = null
    ): AccessibilityNodeInfo? {
        val root = resolveActiveAppRoot(ownPackage)
        AndroidUiTreeExtractor.findFocusedOrEditableNode(root, preferredX, preferredY)?.let { return it }

        // Fallback: scan all visible TYPE_APPLICATION windows in case rootInActiveWindow was IME/system UI
        val allWindows = try { windows } catch (_: Exception) { emptyList() }
        for (win in allWindows.sortedByDescending { try { it.layer } catch (_: Exception) { 0 } }) {
            val winType = try { win.type } catch (_: Exception) { continue }
            if (winType != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val wr = try { win.root } catch (_: Exception) { null } ?: continue
            val wrPkg = try { wr.packageName?.toString() } catch (_: Exception) { null }
            if (wrPkg == ownPackage) continue
            AndroidUiTreeExtractor.findFocusedOrEditableNode(wr, preferredX, preferredY)?.let { return it }
        }
        return null
    }

    fun findSubmitNode(ownPackage: String): AccessibilityNodeInfo? {
        val root = resolveActiveAppRoot(ownPackage) ?: return null
        val keywords = setOf("send", "send message", "भेजें", "search", "खोजें", "go", "done", "submit", "enter")
        val idHints = listOf(
            "send", "send_btn", "btn_send", "send_button", "composer_send",
            "search_go_btn", "search_btn", "ib_search",
            "row_thread_composer_button_send", "direct_thread_send_button"
        )
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 28) return null
            val isEditable = try { node.isEditable } catch (_: Exception) { false }
            if (!isEditable) {
                val txt = try { node.text?.toString()?.trim()?.lowercase().orEmpty() } catch (_: Exception) { "" }
                val desc = try { node.contentDescription?.toString()?.trim()?.lowercase().orEmpty() } catch (_: Exception) { "" }
                val viewId = try { node.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty() } catch (_: Exception) { "" }
                val matchedLabel = txt in keywords ||
                    desc in keywords ||
                    idHints.any { viewId == it || viewId.endsWith("_send") }
                val clickableAndVisible = try {
                    node.isClickable && node.isVisibleToUser
                } catch (_: Exception) {
                    false
                }
                if (clickableAndVisible && matchedLabel) {
                    return node
                }
            }
            val count = try { node.childCount } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                walk(try { node.getChild(i) } catch (_: Exception) { null }, depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0)
    }

    fun focusNode(node: AccessibilityNodeInfo): Boolean {
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        } catch (_: Exception) {
            false
        }
    }

    fun readNonHintText(node: AccessibilityNodeInfo, clearFirst: Boolean): String {
        if (clearFirst) return ""
        return try {
            node.refresh()
            val showingHint = node.isShowingHintText
            val raw = node.text?.toString().orEmpty()
            val hint = node.hintText?.toString().orEmpty()
            if (showingHint || (hint.isNotEmpty() && raw == hint)) "" else raw
        } catch (_: Exception) {
            ""
        }
    }

    fun setTextDirect(node: AccessibilityNodeInfo, text: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Exception) {
            false
        }
    }

    suspend fun pasteTextViaClipboard(
        node: AccessibilityNodeInfo,
        text: String,
        replaceAll: Boolean
    ): Boolean = withContext(Dispatchers.Main) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val previousClip = try { cm.primaryClip } catch (_: Exception) { null }
            val marker = "slidex_input"
            val clip = ClipData.newPlainText(marker, text).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    description.extras = PersistableBundle().apply {
                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                }
            }
            cm.setPrimaryClip(clip)

            node.refresh()
            if (replaceAll) {
                val showingHint = try { node.isShowingHintText } catch (_: Exception) { false }
                val curLen = if (showingHint) 0 else try { node.text?.length ?: 0 } catch (_: Exception) { 0 }
                if (curLen > 0) {
                    val selArgs = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, curLen)
                    }
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                }
            }
            val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)

            // Restore user's previous clipboard (or wipe our temporary clip) after slow apps finish reading it
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    val currentLabel = cm.primaryClipDescription?.label?.toString()
                    if (currentLabel == marker) {
                        if (previousClip != null) {
                            cm.setPrimaryClip(previousClip)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            cm.clearPrimaryClip()
                        } else {
                            cm.setPrimaryClip(ClipData.newPlainText("", ""))
                        }
                    }
                } catch (_: Exception) {
                }
            }, 500L)

            pasted
        } catch (_: Exception) {
            false
        }
    }

    fun performImeEnter(node: AccessibilityNodeInfo): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
    }

    fun moveSelectionEnd(node: AccessibilityNodeInfo, length: Int) {
        try {
            val args = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, length)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
        } catch (_: Exception) {
        }
    }

    fun getCharacterScreenCenter(node: AccessibilityNodeInfo, charIndex: Int): Pair<Float, Float>? {
        return try {
            node.refresh()
            val args = Bundle().apply {
                putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, charIndex.coerceAtLeast(0))
                putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, 1)
            }
            val ok = node.refreshWithExtraData(
                AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY,
                args
            )
            if (!ok) return null
            val rects = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                node.extras?.getParcelableArray(
                    AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY,
                    RectF::class.java
                )
            } else {
                @Suppress("DEPRECATION")
                node.extras?.getParcelableArray(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)
            }
            val r = rects?.firstOrNull() as? RectF ?: return null
            if (r.isEmpty) return null
            r.centerX() to r.centerY()
        } catch (_: Exception) {
            null
        }
    }

    fun getNodeScreenBounds(node: AccessibilityNodeInfo): Rect {
        val rect = Rect()
        try {
            node.refresh()
            node.getBoundsInScreen(rect)
        } catch (_: Exception) {
        }
        return rect
    }

    private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val ok = try {
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        deferred.complete(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        deferred.complete(false)
                    }
                },
                null
            )
        } catch (_: Exception) {
            false
        }
        if (!ok) return false
        return withTimeoutOrNull(2_500L) { deferred.await() } ?: false
    }

    companion object {
        @Volatile
        var instance: SlideXAccessibilityService? = null
            private set

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()
    }
}
