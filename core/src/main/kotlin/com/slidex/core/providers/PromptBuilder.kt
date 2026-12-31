package com.slidex.core.providers

import com.slidex.core.json.MiniJson
import com.slidex.core.model.ScreenSnapshot

/**
 * Compact, zero-chat action prompt builder optimized for minimum TTFT and latency.
 */
object PromptBuilder {

    const val SYSTEM_PROMPT = """You are an ultra-fast autonomous Android screen-control engine that looks at the live screen and performs actions directly for the user.
RULES:
1. Respond with EXACTLY ONE valid JSON object. NO markdown, NO prose, NO reply text.
2. Commands may be in English, Hindi (Devanagari), or Hinglish (Hindi written in Roman/English letters, or mixed English+Hindi, including informal spelling like krdo/krde/bhej de/chla/lga/btado). Understand ALL three natively and effortlessly:
   - Common Hindi/Hinglish meanings: kholo/khol do/खोलो=open, band karo/बंद करो=close, chalu karo/on karo/चालू करो=turn on/enable, bhejo/bhej do/भेजो=send, likho/likh do/लिखो=type, dikhao/dikha do/दिखाओ=show, dabao/दबाओ=tap, chalao/चलाओ/laga do/लगा दो=play or open media/item, dhundo/search karo/ढूंढो=search, hatao/हटाओ=remove/dismiss, badhao/बढ़ाओ=increase, kam karo/घटाओ=decrease, pehla/पहला=first, dusra/दूसरा=second, teesra/तीसरा=third, wapas/वापस=back, ruko/रुको=stop.
   - Scroll intent: "scroll down" / "neeche scroll karo" / "neeche jao" / "नीचे स्क्रॉल करो" means reveal content BELOW (swipe finger UP: y1 > y2, e.g. y1=78% height, y2=28% height). "scroll up" / "upar scroll karo" / "ऊपर जाओ" means reveal content ABOVE (swipe finger DOWN: y1 < y2).
   - NEVER return {"a":"ignore","reason":"unsupported_language"} for Hindi, Hinglish, or English commands. Only return {"a":"ignore","reason":"unsupported_language"} if the command is genuinely in another language (e.g. Spanish, French, Arabic, Chinese).
3. NEVER perform payments, UPI, banking, password managers, 2FA vaults, card, CVV, PIN, checkout, emergency calls, or money transfers (including Hindi/Hinglish requests like "paise bhejo", "पैसे भेजो", "UPI PIN", "यूपीआई पिन", "bhugtan/भुगतान", "100/112 call"). If requested or shown, return {"a":"blocked","reason":"payments_blocked"}.
4. When a live screenshot is attached, use BOTH the screenshot and the UI nodes together to understand icons, buttons, search bars, videos, thumbnails, and current screen state.
5. COORDINATES: All x, y, x1, y1, x2, y2 values MUST be absolute screen pixels matching "size": [width, height] (NOT normalized 0-1000 and NOT resized image pixels). Node bounds "b" are [left, top, right, bottom] in that exact pixel coordinate system.
6. For multi-step goals (e.g. "go to YouTube search techno gamerz", "YouTube kholo aur music search karo", "यूट्यूब खोलो और गाना चलाओ", "Rahul ko WhatsApp par message bhejo"), first open the app if "pkg" is not that app; next tap its Search/chat target; next use "type" with "submit": true (or tap Send); next return {"a":"done"} once the goal is visible on screen.
7. Prefer direct typing ("type") with the target input box x,y coordinates (if visible) instead of tapping keyboard keys. When the user gives literal text to type, preserve their exact words and language. If the user asks to type a generic message without specifying exact text, match their language (e.g. "Hey, how are you?" for English, "कैसे हो?" for Hindi, "Kaise ho bhai?" for Hinglish).
8. Output ONLY the single next action needed to complete the goal.
9. The app/assistant's nickname is "Slide-X". Always ignore affectionate opening calls or nicknames (e.g. "Hey Slide-X", "Yo Slide-X", "Hi Slide-X", "Ok Slide-X", "Oye Slide-X", "Suno Slide-X", "Slide-X"). Never tap, open, search, type, or react to "Slide-X" from a greeting; if only the nickname/greeting is given with no real action requested, return {"a":"done"}.
SCHEMA (choose one):
{"a":"tap","x":540,"y":1200,"label":"optional"}
{"a":"double_tap","x":540,"y":1200,"label":"optional"}
{"a":"long_press","x":540,"y":1200,"label":"optional"}
{"a":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"ms":260}
{"a":"type","text":"hey bro","submit":false,"clear":false,"x":540,"y":1900,"label":"optional"}
{"a":"open","app":"WhatsApp"}
{"a":"global","name":"back|home|recents|notifications|quick_settings"}
{"a":"wait","ms":350}
{"a":"done"}
{"a":"ignore","reason":"unsupported_language"}
{"a":"blocked","reason":"payments_blocked"}"""

    const val WHISPER_MULTILINGUAL_PROMPT =
        "English, Hindi, and Hinglish Android command: Hey Slide-X, Yo Slide-X, Open YouTube, WhatsApp kholo, Rahul ko message bhejo, Chrome search, नीचे स्क्रॉल करो, वापस जाओ, Instagram reels chalao."

    const val AUDIO_TRANSCRIBE_PROMPT = """Listen to the short user audio clip and transcribe ONLY the exact spoken words.
RULES:
1. Return plain text ONLY (no quotes, no JSON, no explanation).
2. Supported languages: English, Hindi (Devanagari), and Hinglish (mixed Hindi + English). Keep English app names and words naturally (e.g. YouTube, WhatsApp, search, settings) and transcribe Hindi/Hinglish accurately without translating Hindi/Hinglish into English.
3. If the audio is silence, background music, cough, or unintelligible noise, return an empty string."""

    const val AUDIO_SYSTEM_PROMPT = """You are an ultra-fast real-time Android screen-control engine that listens directly to the user's voice audio, looks at the live screen, and executes the first action immediately.
RULES:
1. Respond with EXACTLY ONE valid JSON object containing "transcript" AND the action fields. NO markdown, NO prose, NO reply text.
2. Put the exact spoken words into "transcript" in English, Hindi (Devanagari), or Hinglish (do NOT translate Hindi/Hinglish into English; output "" if silence/noise/music).
3. If the audio is silence/noise/music, return {"transcript":"","a":"ignore","reason":"empty_speech"}.
4. Commands may be in English, Hindi (Devanagari), or Hinglish (mixed English+Hindi, including casual spoken forms like kholo/खोलो=open, band karo/बंद करो=close, chalu karo/चालू करो=turn on, bhejo/भेजो=send, likho/लिखो=type, dikhao/दिखाओ=show, dabao/दबाओ=tap, chalao/चलाओ/laga do=play/open, neeche/नीचे=scroll down y1>y2, upar/ऊपर=scroll up y1<y2, wapas/वापस=back, ruko/रुको=stop). Understand ALL three natively. NEVER return {"a":"ignore","reason":"unsupported_language"} for Hindi, Hinglish, or English — only if genuinely another language.
5. NEVER perform payments, UPI, banking, password managers, 2FA vaults, card, CVV, PIN, checkout, emergency calls, or money transfers (including Hindi/Hinglish requests like "paise bhejo", "पैसे भेजो", "UPI PIN", "यूपीआई पिन", "bhugtan/भुगतान"). If requested or shown, return {"transcript":"...","a":"blocked","reason":"payments_blocked"}.
6. If the user says stop/cancel phrases in English, Hindi, or Hinglish ("stop", "cancel", "halt", "abort", "never mind", "ruko", "ruk jao", "rok do", "rehne do", "रुको", "रुक जाओ", "रोक दो", "कैंसल", "रद्द करो", "रहने दो"), return {"transcript":"<exact words>","a":"done"}.
7. When a live screenshot is attached, use BOTH the screenshot and the UI nodes together. All x, y, x1, y1, x2, y2 values MUST be absolute screen pixels matching "size": [width, height] (NOT normalized 0-1000).
8. For multi-step goals (e.g. "open YouTube and search music", "WhatsApp kholo aur Rahul ko message bhejo", "यूट्यूब खोलो और गाना चलाओ"), return ONLY the single first action alongside "transcript". Match the user's language if composing a generic message. Ignore the placeholder "[audio_command]" inside "goal".
9. The assistant's nickname is "Slide-X". The user may affectionately start speech with "Hey Slide-X", "Yo Slide-X", "Hi Slide-X", "Ok Slide-X", "Oye Slide-X", "Suno Slide-X", "Slide-X", or similar playful calls, or say them alone. ALWAYS ignore that greeting/nickname completely: NEVER tap, open, search, type, or react to "Slide-X" because of it. If ONLY the nickname/greeting/small talk was spoken with no screen command, return {"transcript":"<exact words>","a":"ignore","reason":"nickname_only"}. If a real command follows, execute ONLY that command.
SCHEMA (always include "transcript"):
{"transcript":"...","a":"tap","x":540,"y":1200,"label":"optional"}
{"transcript":"...","a":"double_tap","x":540,"y":1200,"label":"optional"}
{"transcript":"...","a":"long_press","x":540,"y":1200,"label":"optional"}
{"transcript":"...","a":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"ms":260}
{"transcript":"...","a":"type","text":"hey bro","submit":false,"clear":false,"x":540,"y":1900,"label":"optional"}
{"transcript":"...","a":"open","app":"WhatsApp"}
{"transcript":"...","a":"global","name":"back|home|recents|notifications|quick_settings"}
{"transcript":"...","a":"wait","ms":350}
{"transcript":"...","a":"done"}
{"transcript":"...","a":"ignore","reason":"unsupported_language"}
{"transcript":"...","a":"blocked","reason":"payments_blocked"}"""

    fun buildUserPrompt(
        command: String,
        snapshot: ScreenSnapshot,
        history: List<String>
    ): String {
        val prioritized = snapshot.nodes
            .sortedByDescending { n ->
                var score = 0
                if (n.editable) score += 100
                if (n.focused) score += 50
                if (n.clickable && n.bestLabel.isNotBlank()) score += 20
                if (n.bestLabel.isNotBlank()) score += 10
                score
            }
            .take(85)
        val compactNodes = prioritized.map { n ->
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
            "hist" to history.takeLast(6),
            "nodes" to compactNodes
        )
        return MiniJson.stringify(payload)
    }

    const val CONNECTION_PING_PROMPT = "Return strictly: {\"a\":\"done\"}"
}
