package com.slidex.core.fastpath

import com.slidex.core.model.AgentAction
import com.slidex.core.model.GlobalActionType
import com.slidex.core.model.GuideShape
import com.slidex.core.model.ScreenSnapshot

/**
 * Zero-LLM deterministic fast-path router (10-80ms total latency on-device).
 * Handles single-step English commands directly without waiting on a cloud/LAN model.
 */
object LocalCommandRouter {

    private val OPEN_APP_REGEX = Regex("^(?:please\\s+)?(?:open|launch|start)\\s+([a-zA-Z0-9][a-zA-Z0-9\\s&.+_-]{0,40})$", RegexOption.IGNORE_CASE)
    private val DOUBLE_TAP_REGEX = Regex("^(?:please\\s+)?(?:double\\s+tap|double\\s+click)\\s+(?:on\\s+)?(?:the\\s+)?(.{1,48})$", RegexOption.IGNORE_CASE)
    private val LONG_PRESS_REGEX = Regex("^(?:please\\s+)?(?:long\\s+press|hold)\\s+(?:on\\s+)?(?:the\\s+)?(.{1,48})$", RegexOption.IGNORE_CASE)
    private val TAP_LABEL_REGEX = Regex("^(?:please\\s+)?(?:tap|click|press|hit|select)\\s+(?:on\\s+)?(?:the\\s+)?(.{1,48})$", RegexOption.IGNORE_CASE)
    private val TYPE_SUBMIT_REGEX = Regex("^(?:please\\s+)?(?:type|write|enter)\\s+(.+?)\\s+(?:and\\s+)?(?:press\\s+enter|submit|search)$", RegexOption.IGNORE_CASE)
    private val TYPE_ONLY_REGEX = Regex("^(?:please\\s+)?(?:type|write|enter)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val POINT_REGEX = Regex("^(?:please\\s+)?(?:point\\s+at|show\\s+me|highlight|circle|box|outline)\\s+(?:where\\s+)?(?:the\\s+)?(.{1,48})$", RegexOption.IGNORE_CASE)

    fun tryRoute(rawCommand: String, snapshot: ScreenSnapshot?): AgentAction? {
        val cmd = rawCommand.trim().replace(Regex("\\s+"), " ")
        val lower = cmd.lowercase()

        // Instant stop/cancel command
        if (lower in setOf("stop", "cancel", "halt", "abort", "never mind")) {
            return AgentAction.Done("stopped")
        }

        // Handle "type X and press enter/search" cleanly before compound guard
        TYPE_SUBMIT_REGEX.matchEntire(cmd)?.let { m ->
            val text = unwrapPairedQuotes(m.groupValues[1].trim())
            if (text.isNotEmpty()) {
                return AgentAction.TypeText(text = text, submitAfter = true)
            }
        }

        // Never fast-path compound multi-step commands like "open WhatsApp and go to ..."
        if (lower.contains(" and ") || lower.contains(" then ")) {
            return null
        }

        // Instant global actions
        when (lower) {
            "back", "go back", "navigate back" -> return AgentAction.Global(GlobalActionType.BACK)
            "home", "go home", "home screen", "close app", "close this" ->
                return AgentAction.Global(GlobalActionType.HOME)
            "recents", "recent apps", "app switcher", "show recents" ->
                return AgentAction.Global(GlobalActionType.RECENTS)
            "notifications", "open notifications", "show notifications", "pull down notifications" ->
                return AgentAction.Global(GlobalActionType.NOTIFICATIONS)
            "quick settings", "open quick settings" ->
                return AgentAction.Global(GlobalActionType.QUICK_SETTINGS)
            "clear text", "clear field", "erase text", "erase field" ->
                return AgentAction.TypeText(text = "", clearFirst = true)
        }

        // Instant smooth swipes / scrolls
        if (snapshot != null && snapshot.screenWidth > 0 && snapshot.screenHeight > 0) {
            val cx = snapshot.screenWidth / 2
            val cy = snapshot.screenHeight / 2
            val dy = (snapshot.screenHeight * 0.30f).toInt()
            val dx = (snapshot.screenWidth * 0.34f).toInt()
            when (lower) {
                "scroll down", "swipe up", "move down", "page down", "scroll downwards" ->
                    return AgentAction.Swipe(cx, cy + dy, cx, cy - dy, 250L)
                "scroll up", "swipe down", "move up", "page up", "scroll upwards" ->
                    return AgentAction.Swipe(cx, cy - dy, cx, cy + dy, 250L)
                "scroll right", "swipe left", "next page" ->
                    return AgentAction.Swipe(cx + dx, cy, cx - dx, cy, 240L)
                "scroll left", "swipe right", "previous page" ->
                    return AgentAction.Swipe(cx - dx, cy, cx + dx, cy, 240L)
            }
        }

        // Instant app launch
        OPEN_APP_REGEX.matchEntire(cmd)?.let { m ->
            val app = m.groupValues[1].trim()
            if (app.isNotEmpty() && !app.equals("notifications", true) && !app.equals("quick settings", true)) {
                return AgentAction.OpenApp(app)
            }
        }

        // Instant direct typing into currently focused field
        TYPE_ONLY_REGEX.matchEntire(cmd)?.let { m ->
            val text = unwrapPairedQuotes(m.groupValues[1].trim())
            if (text.isNotEmpty()) {
                return AgentAction.TypeText(text = text)
            }
        }

        // Instant point/circle/box visual guide on visible UI element
        POINT_REGEX.matchEntire(cmd)?.let { m ->
            if (snapshot != null) {
                val query = m.groupValues[1].trim().removeSuffix("button").removeSuffix("icon").trim()
                val match = findBestNode(query, snapshot)
                if (match != null) {
                    val shape = when {
                        lower.startsWith("circle") -> GuideShape.CIRCLE
                        lower.startsWith("box") || lower.startsWith("outline") -> GuideShape.RECT
                        else -> GuideShape.POINT
                    }
                    val radius = (maxOf(match.bounds.width, match.bounds.height) / 2 + 16).coerceIn(36, 160)
                    return AgentAction.Guide(
                        shape = shape,
                        x = match.bounds.centerX,
                        y = match.bounds.centerY,
                        radiusPx = radius,
                        widthPx = (match.bounds.width + 20).coerceIn(48, snapshot.screenWidth),
                        heightPx = (match.bounds.height + 16).coerceIn(36, snapshot.screenHeight)
                    )
                }
            }
        }

        // Instant double-tap
        DOUBLE_TAP_REGEX.matchEntire(cmd)?.let { m ->
            if (snapshot != null) {
                val query = m.groupValues[1].trim().removeSuffix("button").removeSuffix("icon").trim()
                val match = findBestNode(query, snapshot)
                if (match != null) {
                    return AgentAction.DoubleTap(
                        x = match.bounds.centerX,
                        y = match.bounds.centerY,
                        targetLabel = match.bestLabel,
                        packageName = match.packageName
                    )
                }
            }
        }

        // Instant long-press
        LONG_PRESS_REGEX.matchEntire(cmd)?.let { m ->
            if (snapshot != null) {
                val query = m.groupValues[1].trim().removeSuffix("button").removeSuffix("icon").trim()
                val match = findBestNode(query, snapshot)
                if (match != null) {
                    return AgentAction.LongPress(
                        x = match.bounds.centerX,
                        y = match.bounds.centerY,
                        targetLabel = match.bestLabel,
                        packageName = match.packageName
                    )
                }
            }
        }

        // Instant tap matching visible UI node label
        TAP_LABEL_REGEX.matchEntire(cmd)?.let { m ->
            if (snapshot != null) {
                val query = m.groupValues[1].trim().removeSuffix("button").removeSuffix("icon").trim()
                val match = findBestNode(query, snapshot)
                if (match != null) {
                    return AgentAction.Tap(
                        x = match.bounds.centerX,
                        y = match.bounds.centerY,
                        targetLabel = match.bestLabel,
                        packageName = match.packageName
                    )
                }
            }
        }

        return null
    }

    private fun unwrapPairedQuotes(raw: String): String {
        if (raw.length >= 2) {
            val first = raw.first()
            val last = raw.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return raw.substring(1, raw.length - 1)
            }
        }
        return raw
    }

    private fun findBestNode(query: String, snapshot: ScreenSnapshot) =
        snapshot.nodes
            .filter { it.bestLabel.isNotBlank() && it.bounds.width > 4 && it.bounds.height > 4 }
            .mapNotNull { node ->
                val label = node.bestLabel.lowercase()
                val q = query.lowercase()
                val score = when {
                    label == q -> 100
                    label.startsWith(q) -> 75
                    label.contains(q) -> 55
                    else -> 0
                } + if (node.clickable) 10 else 0
                if (score >= 55) node to score else null
            }
            .maxByOrNull { it.second }
            ?.first
}
