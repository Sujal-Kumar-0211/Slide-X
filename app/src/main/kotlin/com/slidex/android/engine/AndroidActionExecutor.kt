package com.slidex.android.engine

import android.accessibilityservice.AccessibilityService
import com.slidex.android.overlay.FloatingOverlayController
import com.slidex.android.service.SlideXAccessibilityService
import com.slidex.core.model.AgentAction
import com.slidex.core.model.GlobalActionType
import com.slidex.core.model.SafetySettings
import kotlinx.coroutines.delay

/**
 * Executes validated AgentActions on Android:
 * - Clicks / Double-Tap / Long-Press: exact synchronized cursor glide + click ring + gesture
 * - Swipe / Drag: lockstep cursor glide matched to exact gesture duration
 * - Typing: hides black cursor completely, writes directly via ACTION_SET_TEXT, pulses exact
 *           white/gray ring at each letter (glyph coords when supported, input-box fallback otherwise),
 *           and executes IME Enter / Send fallback when submitAfter = true.
 */
class AndroidActionExecutor(
    private val ownPackage: String,
    private val appsIndex: InstalledAppsIndex,
    private val overlay: FloatingOverlayController
) {

    suspend fun execute(action: AgentAction, settings: SafetySettings): Boolean {
        val a11y = SlideXAccessibilityService.instance
        return when (action) {
            is AgentAction.OpenApp -> appsIndex.launchApp(action.appQuery)

            is AgentAction.Global -> {
                if (a11y == null) return false
                val code = when (action.type) {
                    GlobalActionType.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
                    GlobalActionType.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
                    GlobalActionType.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
                    GlobalActionType.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                    GlobalActionType.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                }
                a11y.performGlobal(code)
            }

            is AgentAction.Tap -> {
                if (a11y == null) return false
                val moveMs = overlay.moveCursorSmooth(action.x.toFloat(), action.y.toFloat(), settings.cursorSpeedMultiplier)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                a11y.dispatchTap(action.x.toFloat(), action.y.toFloat())
            }

            is AgentAction.DoubleTap -> {
                if (a11y == null) return false
                val moveMs = overlay.moveCursorSmooth(action.x.toFloat(), action.y.toFloat(), settings.cursorSpeedMultiplier)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                val ok = a11y.dispatchDoubleTap(action.x.toFloat(), action.y.toFloat())
                delay(95L)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                ok
            }

            is AgentAction.LongPress -> {
                if (a11y == null) return false
                val moveMs = overlay.moveCursorSmooth(action.x.toFloat(), action.y.toFloat(), settings.cursorSpeedMultiplier)
                if (moveMs > 0L) delay(moveMs)
                overlay.triggerClickRing(action.x.toFloat(), action.y.toFloat())
                a11y.dispatchLongPress(action.x.toFloat(), action.y.toFloat())
            }

            is AgentAction.Swipe -> {
                if (a11y == null) return false
                val preMove = overlay.moveCursorSmooth(action.startX.toFloat(), action.startY.toFloat(), settings.cursorSpeedMultiplier)
                if (preMove > 0L) delay(preMove.coerceAtMost(140L))
                overlay.moveCursorExactDuration(action.endX.toFloat(), action.endY.toFloat(), action.durationMs)
                a11y.dispatchSwipe(
                    action.startX.toFloat(),
                    action.startY.toFloat(),
                    action.endX.toFloat(),
                    action.endY.toFloat(),
                    action.durationMs
                )
            }

            is AgentAction.TypeText -> executeDirectTyping(a11y, action, settings)

            is AgentAction.Guide -> {
                if (!settings.guideOverlayEnabled) return false
                overlay.showGuide(
                    action.shape,
                    action.x.toFloat(),
                    action.y.toFloat(),
                    action.toX.toFloat(),
                    action.toY.toFloat(),
                    action.radiusPx.toFloat(),
                    action.widthPx.toFloat(),
                    action.heightPx.toFloat()
                )
                true
            }

            is AgentAction.Wait -> {
                delay(action.durationMs)
                true
            }

            is AgentAction.Done, is AgentAction.Ignore, is AgentAction.Blocked -> true
        }
    }

    private suspend fun executeDirectTyping(
        a11y: SlideXAccessibilityService?,
        action: AgentAction.TypeText,
        settings: SafetySettings
    ): Boolean {
        if (a11y == null) return false

        var node = a11y.findEditableNode(ownPackage)
        if (node == null && action.x != null && action.y != null) {
            a11y.dispatchTap(action.x!!.toFloat(), action.y!!.toFloat())
            delay(180L)
            node = a11y.findEditableNode(ownPackage)
        }
        if (node == null) return false

        if (action.clearFirst && action.text.isEmpty()) {
            return a11y.setTextDirect(node, "")
        }

        val showingHint = try { node.isShowingHintText } catch (_: Exception) { false }
        val existing = if (action.clearFirst || showingHint) "" else (node.text?.toString().orEmpty())
        val base = existing
        val toType = action.text
        if (toType.isEmpty()) return true

        val bounds = a11y.getNodeScreenBounds(node)
        val density = a11y.resources.displayMetrics.density

        // Short/normal messages: pulse exact white/gray ring per character with black cursor HIDDEN!
        if (settings.typingRingEnabled && toType.length <= 80) {
            val sb = StringBuilder(base)
            var charIdx = base.length
            for (ch in toType) {
                sb.append(ch)
                val ok = a11y.setTextDirect(node, sb.toString())
                if (!ok) {
                    a11y.setTextDirect(node, base + toType)
                    break
                }
                a11y.moveSelectionEnd(node, sb.length)
                val glyphCenter = a11y.getCharacterScreenCenter(node, charIdx)
                val rx: Float
                val ry: Float
                if (glyphCenter != null) {
                    rx = glyphCenter.first
                    ry = glyphCenter.second
                } else {
                    val estOffset = (charIdx + 1) * 7.5f * density
                    rx = (bounds.left + 18f * density + estOffset).coerceIn(
                        bounds.left + 14f * density,
                        (bounds.right - 18f * density).coerceAtLeast(bounds.left + 16f * density)
                    )
                    ry = bounds.centerY().toFloat()
                }
                overlay.pulseTypingRing(rx, ry)
                charIdx++
                delay(30L)
            }
        } else {
            a11y.setTextDirect(node, base + toType)
            if (settings.typingRingEnabled) {
                overlay.pulseTypingRing(bounds.centerX().toFloat(), bounds.centerY().toFloat())
            }
        }

        if (action.submitAfter) {
            delay(90L)
            if (!a11y.performImeEnter(node)) {
                val submitNode = a11y.findSubmitNode(ownPackage)
                if (submitNode != null) {
                    val sr = a11y.getNodeScreenBounds(submitNode)
                    if (!sr.isEmpty) {
                        overlay.triggerClickRing(sr.centerX().toFloat(), sr.centerY().toFloat())
                        a11y.dispatchTap(sr.centerX().toFloat(), sr.centerY().toFloat())
                    }
                }
            }
        }

        return true
    }
}
