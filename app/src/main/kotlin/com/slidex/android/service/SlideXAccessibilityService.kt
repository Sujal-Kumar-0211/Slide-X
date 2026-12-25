package com.slidex.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.slidex.android.engine.AndroidUiTreeExtractor
import com.slidex.core.model.ScreenSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private var lastScreenshotAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Trees are queried on demand for minimum CPU/battery overhead.
    }

    override fun onInterrupt() {
        // Cooperative cancellation is handled by SlideXForegroundService.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        _connected.value = false
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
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
        if (direct != null && direct.packageName?.toString() != ownPackage) {
            return direct
        }
        // Fallback: find highest-layer visible application window excluding our own overlay
        val allWindows = try { windows } catch (_: Exception) { emptyList() }
        val candidate = allWindows
            .filter {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    it.root != null &&
                    it.root.packageName?.toString() != ownPackage
            }
            .maxByOrNull { it.layer }
        return candidate?.root ?: direct
    }

    fun captureUiSnapshot(ownPackage: String): ScreenSnapshot? {
        val (w, h) = getScreenDimensions()
        val root = resolveActiveAppRoot(ownPackage) ?: return null
        return AndroidUiTreeExtractor.capture(root, w, h, ownPackage)
    }

    suspend fun captureScreenshotBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val now = System.currentTimeMillis()
        if (now - lastScreenshotAtMs < 650L) return null
        lastScreenshotAtMs = now

        val deferred = CompletableDeferred<String?>()
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val base64 = try {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            screenshot.hardwareBuffer.close()
                            if (hw == null) null else {
                                val sw = hw.copy(Bitmap.Config.ARGB_8888, false)
                                hw.recycle()
                                val targetW = 720
                                val scale = (targetW.toFloat() / sw.width.coerceAtLeast(1)).coerceAtMost(1f)
                                val scaled = if (scale < 1f) {
                                    val nw = (sw.width * scale).toInt().coerceAtLeast(1)
                                    val nh = (sw.height * scale).toInt().coerceAtLeast(1)
                                    Bitmap.createScaledBitmap(sw, nw, nh, true).also { sw.recycle() }
                                } else sw
                                val out = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 68, out)
                                scaled.recycle()
                                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                            }
                        } catch (_: Exception) {
                            null
                        }
                        deferred.complete(base64)
                    }

                    override fun onFailure(errorCode: Int) {
                        deferred.complete(null)
                    }
                }
            )
        } catch (_: Exception) {
            deferred.complete(null)
        }
        return withTimeoutOrNull(2_500L) { deferred.await() }
    }

    suspend fun dispatchTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 48L)
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun dispatchDoubleTap(x: Float, y: Float): Boolean {
        val p1 = Path().apply { moveTo(x, y) }
        val p2 = Path().apply { moveTo(x, y) }
        val s1 = GestureDescription.StrokeDescription(p1, 0L, 42L)
        val s2 = GestureDescription.StrokeDescription(p2, 110L, 42L)
        return dispatchGestureSuspend(
            GestureDescription.Builder().addStroke(s1).addStroke(s2).build()
        )
    }

    suspend fun dispatchLongPress(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 560L)
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 900L))
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun performGlobal(globalCode: Int): Boolean {
        return try { performGlobalAction(globalCode) } catch (_: Exception) { false }
    }

    fun findEditableNode(ownPackage: String): AccessibilityNodeInfo? {
        val root = resolveActiveAppRoot(ownPackage) ?: return null
        return AndroidUiTreeExtractor.findFocusedOrEditableNode(root)
    }

    fun findSubmitNode(ownPackage: String): AccessibilityNodeInfo? {
        val root = resolveActiveAppRoot(ownPackage) ?: return null
        val keywords = setOf("send", "search", "go", "done", "submit", "enter")
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 16) return null
            val txt = try { node.text?.toString()?.trim()?.lowercase().orEmpty() } catch (_: Exception) { "" }
            val desc = try { node.contentDescription?.toString()?.trim()?.lowercase().orEmpty() } catch (_: Exception) { "" }
            if (node.isClickable && node.isVisibleToUser && (txt in keywords || desc in keywords)) {
                return node
            }
            val count = try { node.childCount } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                walk(try { node.getChild(i) } catch (_: Exception) { null }, depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0)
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
                node.extras.getParcelableArray(
                    AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY,
                    RectF::class.java
                )
            } else {
                @Suppress("DEPRECATION")
                node.extras.getParcelableArray(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)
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
