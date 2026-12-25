package com.slidex.core.providers

import com.slidex.core.json.MiniJson
import com.slidex.core.json.boolOrNull
import com.slidex.core.json.intOrNull
import com.slidex.core.json.str
import com.slidex.core.model.AgentAction
import com.slidex.core.model.GlobalActionType
import com.slidex.core.model.GuideShape
import com.slidex.core.model.ScreenSnapshot

/**
 * Strict JSON action parser with coordinate clamping and markdown-fence cleanup.
 */
object ActionJsonParser {

    fun parse(rawOutput: String, snapshot: ScreenSnapshot?): AgentAction {
        val cleaned = extractFirstJsonObject(rawOutput)
            ?: return AgentAction.Ignore("invalid_model_output")

        val obj = try {
            MiniJson.parseObject(cleaned)
        } catch (_: Exception) {
            return AgentAction.Ignore("invalid_json")
        }

        val maxW = (snapshot?.screenWidth ?: 1080).coerceAtLeast(1)
        val maxH = (snapshot?.screenHeight ?: 2400).coerceAtLeast(1)

        fun clampX(v: Int?): Int = (v ?: (maxW / 2)).coerceIn(0, maxW)
        fun clampY(v: Int?): Int = (v ?: (maxH / 2)).coerceIn(0, maxH)

        return when (obj.str("a")?.lowercase()?.trim()) {
            "tap", "click" -> AgentAction.Tap(
                x = clampX(obj.intOrNull("x")),
                y = clampY(obj.intOrNull("y")),
                targetLabel = obj.str("label").orEmpty()
            )
            "double_tap", "double_click", "doubletap" -> AgentAction.DoubleTap(
                x = clampX(obj.intOrNull("x")),
                y = clampY(obj.intOrNull("y")),
                targetLabel = obj.str("label").orEmpty()
            )
            "long_press", "longpress" -> AgentAction.LongPress(
                x = clampX(obj.intOrNull("x")),
                y = clampY(obj.intOrNull("y")),
                targetLabel = obj.str("label").orEmpty()
            )
            "swipe", "scroll" -> AgentAction.Swipe(
                startX = clampX(obj.intOrNull("x1") ?: obj.intOrNull("startX")),
                startY = clampY(obj.intOrNull("y1") ?: obj.intOrNull("startY")),
                endX = clampX(obj.intOrNull("x2") ?: obj.intOrNull("endX")),
                endY = clampY(obj.intOrNull("y2") ?: obj.intOrNull("endY")),
                durationMs = (obj.intOrNull("ms")?.toLong() ?: 260L).coerceIn(100L, 900L)
            )
            "type", "input" -> AgentAction.TypeText(
                text = obj.str("text").orEmpty(),
                x = obj.intOrNull("x")?.let { it.coerceIn(0, maxW) },
                y = obj.intOrNull("y")?.let { it.coerceIn(0, maxH) },
                clearFirst = obj.boolOrNull("clear") ?: false,
                submitAfter = obj.boolOrNull("submit") ?: false,
                targetLabel = obj.str("label").orEmpty()
            )
            "open", "open_app" -> {
                val app = obj.str("app").orEmpty().trim()
                if (app.isEmpty()) AgentAction.Ignore("empty_app") else AgentAction.OpenApp(app)
            }
            "global" -> when (obj.str("name")?.lowercase()?.trim()) {
                "back" -> AgentAction.Global(GlobalActionType.BACK)
                "home" -> AgentAction.Global(GlobalActionType.HOME)
                "recents" -> AgentAction.Global(GlobalActionType.RECENTS)
                "notifications" -> AgentAction.Global(GlobalActionType.NOTIFICATIONS)
                "quick_settings" -> AgentAction.Global(GlobalActionType.QUICK_SETTINGS)
                else -> AgentAction.Ignore("unknown_global")
            }
            "guide" -> {
                val shape = when (obj.str("shape")?.lowercase()) {
                    "circle" -> GuideShape.CIRCLE
                    "arrow" -> GuideShape.ARROW
                    "rect", "box", "rectangle" -> GuideShape.RECT
                    else -> GuideShape.POINT
                }
                val x = clampX(obj.intOrNull("x"))
                val y = clampY(obj.intOrNull("y"))
                AgentAction.Guide(
                    shape = shape,
                    x = x,
                    y = y,
                    toX = obj.intOrNull("x2")?.coerceIn(0, maxW) ?: x,
                    toY = obj.intOrNull("y2")?.coerceIn(0, maxH) ?: y,
                    radiusPx = (obj.intOrNull("r") ?: 64).coerceIn(24, 220),
                    widthPx = (obj.intOrNull("w") ?: 180).coerceIn(40, maxW),
                    heightPx = (obj.intOrNull("h") ?: 72).coerceIn(32, maxH)
                )
            }
            "wait" -> AgentAction.Wait((obj.intOrNull("ms")?.toLong() ?: 350L).coerceIn(100L, 2500L))
            "done" -> AgentAction.Done(obj.str("summary").orEmpty())
            "blocked" -> AgentAction.Blocked(obj.str("reason") ?: "payments_blocked")
            "ignore" -> AgentAction.Ignore(obj.str("reason") ?: "ignored")
            else -> AgentAction.Ignore("unknown_action")
        }
    }

    private fun extractFirstJsonObject(raw: String): String? {
        val stripped = raw
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
            .trim()
        val start = stripped.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until stripped.length) {
            val ch = stripped[i]
            when {
                escape -> escape = false
                ch == '\\' && inString -> escape = true
                ch == '"' -> inString = !inString
                !inString && ch == '{' -> depth++
                !inString && ch == '}' -> {
                    depth--
                    if (depth == 0) {
                        return stripped.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }
}
