package com.slidex.android.engine

import android.accessibilityservice.AccessibilityService
import com.slidex.android.overlay.FloatingOverlayController
import com.slidex.android.service.SlideXAccessibilityService
import com.slidex.core.model.AgentAction
import com.slidex.core.model.GlobalActionType
import com.slidex.core.model.SafetySettings
import com.slidex.core.model.ScreenNode
import com.slidex.core.model.ScreenSnapshot
import com.slidex.core.safety.PaymentBlockPolicy
import kotlinx.coroutines.delay

/**
 * Executes validated AgentActions on Android:
 * - OpenApp: moves cursor smoothly to the visible app icon on Home/App Drawer and taps it
 *            (navigating Home first if inside another app), falling back smoothly to launch intent.
 * - Global: glides cursor to the corresponding gesture zone with click/swipe feedback.
 * - Clicks / Double-Tap / Long-Press: exact synchronized cursor glide + click ring + gesture.
 * - Swipe / Drag: lockstep cursor glide matched to exact gesture duration.
 * - Typing: glides cursor to the target input box, focuses/taps if needed, hides black cursor
 *           completely, types via ACTION_SET_TEXT with per-letter ring pulse + verification +
 *           clipboard ACTION_PASTE fallback for stubborn apps (WhatsApp/Chrome/Compose/WebView).
 */
class AndroidActionExecutor(
    private val ownPackage: String,
    private val appsIndex: InstalledAppsIndex,
    private val overlay: FloatingOverlayController
) {

    suspend fun execute(action: AgentAction, settings: SafetySettings): Boolean {
        val a11y = SlideXAccessibilityService.instance
        return when (action) {
            is AgentAction.OpenApp -> executeOpenApp(a11y, action)

            is AgentAction.Global -> executeGlobal(a11y, action)

            is AgentAction.Tap -> {
                if (a11y == null) return false
                val moveMs = overlay.moveCursorSmooth(action.x.toFloat(), action.y.toFloat())
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                a11y.dispatchTap(action.x.toFloat(), action.y.toFloat())
            }

            is AgentAction.DoubleTap -> {
                if (a11y == null) return false
                val moveMs = overlay.moveCursorSmooth(action.x.toFloat(), action.y.toFloat())
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                val ok = a11y.dispatchDoubleTap(action.x.toFloat(), action.y.toFloat())
                delay(95L)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                ok
            }

            is AgentAction.LongPress -> {
                if (a11y == null) return false
                val moveMs = overlay.moveCursorSmooth(action.x.toFloat(), action.y.toFloat())
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                a11y.dispatchLongPress(action.x.toFloat(), action.y.toFloat())
            }

            is AgentAction.Swipe -> {
                if (a11y == null) return false
                val preMove = overlay.moveCursorSmooth(action.startX.toFloat(), action.startY.toFloat())
                if (preMove > 0L) delay(preMove)
                val swipeMs = action.durationMs.coerceIn(220L, 480L)
                overlay.moveCursorExactDuration(action.endX.toFloat(), action.endY.toFloat(), swipeMs)
                a11y.dispatchSwipe(
                    action.startX.toFloat(),
                    action.startY.toFloat(),
                    action.endX.toFloat(),
                    action.endY.toFloat(),
                    swipeMs
                )
            }

            is AgentAction.TypeText -> executeDirectTyping(a11y, action, settings)

            is AgentAction.Wait -> {
                delay(action.durationMs)
                true
            }

            is AgentAction.Done, is AgentAction.Ignore, is AgentAction.Blocked -> true
        }
    }

    private suspend fun executeOpenApp(
        a11y: SlideXAccessibilityService?,
        action: AgentAction.OpenApp
    ): Boolean {
        val targetPkg = appsIndex.findPackage(action.appQuery) ?: return false
        if (PaymentBlockPolicy.isBlockedPackage(targetPkg)) return false
        val displayLabel = appsIndex.getAppDisplayLabel(targetPkg)

        if (a11y == null) {
            return appsIndex.launchApp(action.appQuery)
        }

        val activePkg = a11y.getActivePackageName(ownPackage)
        if (activePkg == targetPkg) {
            return true
        }

        val launcherPkg = appsIndex.getDefaultLauncherPackage()
        if (isLikelyLauncher(activePkg, launcherPkg)) {
            val currentSnap = a11y.captureUiSnapshot(ownPackage)
            val iconNode = currentSnap?.let { snap ->
                findAppIconNode(snap, action.appQuery, displayLabel)
            }
            if (iconNode != null) {
                val ix = iconNode.bounds.centerX.toFloat()
                val iy = iconNode.bounds.centerY.toFloat()
                val moveMs = overlay.moveCursorSmooth(ix, iy)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(ix, iy)
                if (a11y.dispatchTap(ix, iy)) {
                    var waited = 0L
                    while (waited < 350L) {
                        delay(70L)
                        waited += 70L
                        if (a11y.getActivePackageName(ownPackage) == targetPkg) return true
                    }
                }
            }
        }

        // Launch directly in <10ms whenever inside another app or icon is on another page
        return appsIndex.launchApp(action.appQuery)
    }

    private suspend fun executeGlobal(
        a11y: SlideXAccessibilityService?,
        action: AgentAction.Global
    ): Boolean {
        if (a11y == null) return false
        val (w, h) = a11y.getScreenDimensions()
        when (action.type) {
            GlobalActionType.BACK -> {
                val tx = w * 0.25f
                val ty = h * 0.94f
                val moveMs = overlay.moveCursorSmooth(tx, ty)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(tx, ty)
                return a11y.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
            }
            GlobalActionType.HOME -> {
                val tx = w * 0.50f
                val ty = h * 0.94f
                val moveMs = overlay.moveCursorSmooth(tx, ty)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(tx, ty)
                return a11y.performGlobal(AccessibilityService.GLOBAL_ACTION_HOME)
            }
            GlobalActionType.RECENTS -> {
                val tx = w * 0.75f
                val ty = h * 0.94f
                val moveMs = overlay.moveCursorSmooth(tx, ty)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(tx, ty)
                return a11y.performGlobal(AccessibilityService.GLOBAL_ACTION_RECENTS)
            }
            GlobalActionType.NOTIFICATIONS -> {
                val sx = w * 0.50f
                val sy = h * 0.04f
                val pre = overlay.moveCursorSmooth(sx, sy)
                if (pre > 0L) delay(pre)
                overlay.moveCursorExactDurationAndWait(sx, h * 0.36f, 260L)
                return a11y.performGlobal(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            }
            GlobalActionType.QUICK_SETTINGS -> {
                val sx = w * 0.50f
                val sy = h * 0.04f
                val pre = overlay.moveCursorSmooth(sx, sy)
                if (pre > 0L) delay(pre)
                overlay.moveCursorExactDurationAndWait(sx, h * 0.52f, 280L)
                return a11y.performGlobal(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            }
        }
    }

    private fun isLikelyLauncher(currentPkg: String, defaultLauncherPkg: String?): Boolean {
        if (currentPkg.isBlank()) return false
        if (!defaultLauncherPkg.isNullOrBlank() && currentPkg == defaultLauncherPkg) return true
        val lower = currentPkg.lowercase()
        return lower.contains("launcher") ||
            lower.contains("quickstep") ||
            lower.contains("miui.home") ||
            lower.contains("trebuchet") ||
            lower.contains("oneui.home") ||
            lower.contains("oplus.launcher") ||
            lower.contains("coloros.launcher") ||
            lower.contains("bbk.launcher") ||
            lower.contains("hios.launcher")
    }

    private fun findAppIconNode(
        snapshot: ScreenSnapshot,
        appQuery: String,
        displayLabel: String?
    ): ScreenNode? {
        val queries = listOfNotNull(
            displayLabel?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            appQuery.trim().lowercase().takeIf { it.isNotEmpty() }
        ).distinct()
        if (queries.isEmpty()) return null

        return snapshot.nodes
            .filter { it.bestLabel.isNotBlank() && it.bounds.width > 12 && it.bounds.height > 12 }
            .mapNotNull { node ->
                val textL = node.text.trim().lowercase()
                val descL = node.contentDesc.trim().lowercase()
                val best = node.bestLabel.lowercase()
                var score = 0
                for (q in queries) {
                    val s = when {
                        textL == q || descL == q -> 100
                        best.startsWith(q) && best.length <= q.length + 12 -> 75
                        else -> 0
                    }
                    if (s > score) score = s
                }
                if (score > 0) {
                    score += if (node.clickable) 10 else 0
                    node to score
                } else {
                    null
                }
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private suspend fun executeDirectTyping(
        a11y: SlideXAccessibilityService?,
        action: AgentAction.TypeText,
        settings: SafetySettings
    ): Boolean {
        if (a11y == null) return false

        var node = a11y.findEditableNode(ownPackage, action.x, action.y)
        var tappedInputAlready = false

        // If explicit coordinates were given, make sure the cursor moves there and taps if the current node doesn't match
        if (action.x != null && action.y != null) {
            val tx = action.x!!.toFloat()
            val ty = action.y!!.toFloat()
            val alreadyTargeted = node != null &&
                (try { node.isFocused } catch (_: Exception) { false }) &&
                a11y.getNodeScreenBounds(node).let { r ->
                    action.x!! in (r.left - 28)..(r.right + 28) &&
                        action.y!! in (r.top - 28)..(r.bottom + 28)
                }
            if (!alreadyTargeted) {
                val moveMs = overlay.moveCursorSmooth(tx, ty)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(tx, ty)
                a11y.dispatchTap(tx, ty)
                tappedInputAlready = true
                delay(90L)
                node = a11y.findEditableNode(ownPackage, action.x, action.y) ?: node
            }
        }

        if (node == null) return false

        var bounds = a11y.getNodeScreenBounds(node)
        val isFocusedNow = try { node.isFocused } catch (_: Exception) { false }
        if (!isFocusedNow && !bounds.isEmpty && !tappedInputAlready) {
            // Move cursor smoothly to the input box and click it so WhatsApp / Chrome / Compose actually focuses it!
            val cx = bounds.centerX().toFloat()
            val cy = bounds.centerY().toFloat()
            val moveMs = overlay.moveCursorSmooth(cx, cy)
            if (moveMs > 0L) delay(moveMs)
            overlay.triggerClickRing(cx, cy)
            a11y.dispatchTap(cx, cy)
            a11y.focusNode(node)
            delay(90L)
            node = a11y.findEditableNode(ownPackage, bounds.centerX(), bounds.centerY()) ?: node
            bounds = a11y.getNodeScreenBounds(node)
        } else if (!isFocusedNow) {
            // Avoid double-tapping WebView/Compose fields that report isFocused=false right after a tap
            a11y.focusNode(node)
        } else if (!bounds.isEmpty) {
            // Glide smoothly to the active input box before hiding arrow to type
            val cx = bounds.centerX().toFloat()
            val cy = bounds.centerY().toFloat()
            val moveMs = overlay.moveCursorSmooth(cx, cy)
            if (moveMs > 0L) delay(moveMs)
        }

        try { node.refresh() } catch (_: Exception) {}

        if (action.clearFirst && action.text.isEmpty()) {
            val cleared = a11y.setTextDirect(node, "")
            return if (cleared) true else a11y.pasteTextViaClipboard(node, "", replaceAll = true)
        }

        val isPassword = try { node.isPassword } catch (_: Exception) { false }
        val existing = a11y.readNonHintText(node, action.clearFirst)
        val base = existing
        val toType = action.text
        if (toType.isEmpty()) return true
        val targetFull = base + toType

        val density = a11y.resources.displayMetrics.density
        // Apply text atomically in one IPC call to prevent selection jumps or character scrambling in Compose/Chrome/chats.
        val setTextReportedOk = a11y.setTextDirect(node, targetFull)
        if (setTextReportedOk) {
            a11y.moveSelectionEnd(node, targetFull.length)
        }
        if (settings.typingRingEnabled && (!bounds.isEmpty || !isPassword)) {
            val steps = if (isPassword) 1 else minOf((toType.length / 3).coerceAtLeast(2), 5)
            for (i in 0 until steps) {
                val glyphCenter = if (!isPassword && setTextReportedOk && i == steps - 1) {
                    a11y.getCharacterScreenCenter(node, (targetFull.length - 1).coerceAtLeast(0))
                } else {
                    null
                }
                val rx: Float
                val ry: Float
                if (glyphCenter != null) {
                    rx = glyphCenter.first
                    ry = glyphCenter.second
                } else if (!bounds.isEmpty) {
                    val frac = if (steps == 1) 0.5f else (i + 1).toFloat() / (steps + 1).toFloat()
                    rx = (bounds.left + 16f * density + (bounds.width() - 32f * density).coerceAtLeast(0f) * frac * 0.7f)
                        .coerceIn(bounds.left + 12f * density, (bounds.right - 12f * density).coerceAtLeast(bounds.left + 12f * density))
                    ry = bounds.centerY().toFloat()
                } else {
                    break
                }
                overlay.pulseTypingRing(rx, ry)
                if (i < steps - 1) delay(24L)
            }
        }

        delay(35L)
        var typedOk = false
        var submittedByButton = false
        try {
            val verifiedAfterSetText = verifyTypedText(
                a11y = a11y,
                node = node,
                baseText = base,
                expectedText = toType,
                targetFull = targetFull,
                clearFirst = action.clearFirst,
                isPassword = isPassword,
                actionReportedOk = setTextReportedOk
            )
            typedOk = verifiedAfterSetText

            // Fallback: Clipboard + ACTION_PASTE for stubborn apps (WhatsApp/Chrome/WebView/Compose)
            if (!verifiedAfterSetText) {
                a11y.focusNode(node)
                val afterText = a11y.readNonHintText(node, clearFirst = false)
                val replaceAll = action.clearFirst || (afterText.isNotEmpty() && afterText != base)
                if (replaceAll) {
                    a11y.setTextDirect(node, "")
                } else if (afterText.isNotEmpty()) {
                    a11y.moveSelectionEnd(node, afterText.length)
                }
                val textToPaste = if (replaceAll || afterText.isEmpty()) targetFull else toType
                val pasteOk = a11y.pasteTextViaClipboard(node, textToPaste, replaceAll = replaceAll)
                if (settings.typingRingEnabled && !bounds.isEmpty) {
                    val steps = minOf(toType.length, 4).coerceAtLeast(1)
                    for (i in 0 until steps) {
                        val rx = (bounds.left + 20f * density + i * 18f * density)
                            .coerceAtMost((bounds.right - 18f * density).coerceAtLeast(bounds.left + 20f * density))
                        overlay.pulseTypingRing(rx, bounds.centerY().toFloat())
                        delay(24L)
                    }
                }
                delay(50L)
                typedOk = verifyTypedText(
                    a11y = a11y,
                    node = node,
                    baseText = base,
                    expectedText = toType,
                    targetFull = targetFull,
                    clearFirst = action.clearFirst,
                    isPassword = isPassword,
                    actionReportedOk = pasteOk
                )
            }

            if (!typedOk) return false

            if (action.submitAfter) {
                val nodePkg = try { node.packageName?.toString().orEmpty().lowercase() } catch (_: Exception) { "" }
                val preferButton = nodePkg.contains("whatsapp") ||
                    nodePkg.contains("telegram") ||
                    nodePkg.contains("instagram") ||
                    nodePkg.contains("orca") ||
                    nodePkg.contains("discord") ||
                    nodePkg.contains("mms") ||
                    nodePkg.contains("messaging")
                delay(if (preferButton) 90L else 45L)

                var submitted = false
                if (preferButton) {
                    submittedByButton = tapSubmitButton(a11y)
                    if (!submittedByButton) {
                        // Allow chat apps ~80ms extra for mic icon -> Send button layout animation
                        delay(80L)
                        submittedByButton = tapSubmitButton(a11y)
                    }
                    submitted = submittedByButton
                }
                if (!submitted) {
                    submitted = a11y.performImeEnter(node)
                }
                if (!submitted && !preferButton) {
                    submittedByButton = tapSubmitButton(a11y)
                }
            }

            return true
        } finally {
            if (!submittedByButton) {
                overlay.restoreCursorAfterTyping()
            }
        }
    }

    private suspend fun tapSubmitButton(
        a11y: SlideXAccessibilityService
    ): Boolean {
        val submitNode = a11y.findSubmitNode(ownPackage) ?: return false
        val sr = a11y.getNodeScreenBounds(submitNode)
        if (sr.isEmpty) return false
        val sx = sr.centerX().toFloat()
        val sy = sr.centerY().toFloat()
        val moveMs = overlay.moveCursorSmooth(sx, sy)
        if (moveMs > 0L) delay(moveMs)
        overlay.triggerClickRing(sx, sy)
        return a11y.dispatchTap(sx, sy)
    }

    private fun verifyTypedText(
        a11y: SlideXAccessibilityService,
        node: android.view.accessibility.AccessibilityNodeInfo,
        baseText: String,
        expectedText: String,
        targetFull: String,
        clearFirst: Boolean,
        isPassword: Boolean,
        actionReportedOk: Boolean
    ): Boolean {
        if (isPassword) return actionReportedOk
        val actual = a11y.readNonHintText(node, clearFirst = false)
        if (actual.isEmpty()) return false
        if (clearFirst) {
            return actual.trim().equals(expectedText.trim(), ignoreCase = true)
        }
        if (actual.contains(targetFull)) return true
        return actionReportedOk && actual.length > baseText.length && actual.contains(expectedText)
    }
}
