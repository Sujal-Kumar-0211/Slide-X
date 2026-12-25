package com.slidex.core.providers

import com.slidex.core.json.MiniJson
import com.slidex.core.model.ScreenSnapshot

/**
 * Compact, zero-chat action prompt builder optimized for minimum TTFT and latency.
 */
object PromptBuilder {

    const val SYSTEM_PROMPT = """You are an ultra-fast Android screen-control engine.
RULES:
1. Respond with EXACTLY ONE valid JSON object. NO markdown, NO prose, NO reply text.
2. Commands must be in English ONLY. If the command is not English, return {"a":"ignore","reason":"non_english"}.
3. NEVER perform payments, UPI, banking, card, CVV, PIN, checkout, or money transfers. If requested or shown, return {"a":"blocked","reason":"payments_blocked"}.
4. Prefer direct typing ("type") into the focused text field instead of tapping keyboard keys.
5. Output ONLY the single next action needed to complete the goal.
SCHEMA (choose one):
{"a":"tap","x":540,"y":1200,"label":"optional"}
{"a":"double_tap","x":540,"y":1200,"label":"optional"}
{"a":"long_press","x":540,"y":1200,"label":"optional"}
{"a":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"ms":260}
{"a":"type","text":"hey bro","submit":false,"clear":false,"x":540,"y":1900,"label":"optional"}
{"a":"open","app":"WhatsApp"}
{"a":"global","name":"back|home|recents|notifications|quick_settings"}
{"a":"guide","shape":"point|circle|arrow|rect","x":540,"y":900,"x2":540,"y2":900,"r":64,"w":220,"h":80}
{"a":"wait","ms":350}
{"a":"done"}
{"a":"ignore","reason":"non_english"}
{"a":"blocked","reason":"payments_blocked"}"""

    fun buildUserPrompt(
        command: String,
        snapshot: ScreenSnapshot,
        history: List<String>
    ): String {
        val compactNodes = snapshot.nodes.take(65).map { n ->
            val flags = buildString {
                if (n.clickable) append('C')
                if (n.editable) append('E')
                if (n.scrollable) append('S')
                if (n.focused) append('F')
            }
            MiniJson.obj(
                "t" to n.bestLabel.take(48),
                "b" to listOf(n.bounds.left, n.bounds.top, n.bounds.right, n.bounds.bottom),
                "f" to flags
            )
        }
        val payload = MiniJson.obj(
            "goal" to command,
            "pkg" to snapshot.packageName,
            "size" to listOf(snapshot.screenWidth, snapshot.screenHeight),
            "hist" to history.takeLast(4),
            "nodes" to compactNodes
        )
        return MiniJson.stringify(payload)
    }

    const val CONNECTION_PING_PROMPT = "Return strictly: {\"a\":\"done\"}"
}
