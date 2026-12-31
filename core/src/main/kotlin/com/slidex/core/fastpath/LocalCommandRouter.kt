package com.slidex.core.fastpath

import com.slidex.core.language.CommandAddressSanitizer
import com.slidex.core.model.AgentAction
import com.slidex.core.model.GlobalActionType
import com.slidex.core.model.ScreenSnapshot

/**
 * Zero-LLM deterministic fast-path router (10-80ms total latency on-device).
 * Handles single-step English, Hindi (Devanagari), and Hinglish commands directly
 * without waiting on a cloud/LAN model.
 */
object LocalCommandRouter {

    private val TRAILING_PUNCT_REGEX = Regex("[.!?,।॥]+$")
    private val POLITE_PREFIX_REGEX = Regex("^(?:please|pls|kripya|kripaya|bhai|bhaiya|yaar|dost|zara|jara|कृपया|भाई|भैया|यार|ज़रा|जरा)\\s+", RegexOption.IGNORE_CASE)
    private val POLITE_SUFFIX_REGEX = Regex("\\s+(?:please|pls|kripya|kripaya|bhai|bhaiya|yaar|dost|na|ji|boss|कृपया|भाई|भैया|यार|ज़रा|जरा|जी|ना)$", RegexOption.IGNORE_CASE)

    // English regexes
    private val OPEN_APP_EN_REGEX = Regex("^(?:open|launch|start)\\s+(?:the\\s+|my\\s+)?([\\p{L}0-9][\\p{L}0-9\\s&.+_-]{0,40})$", RegexOption.IGNORE_CASE)
    private val DOUBLE_TAP_EN_REGEX = Regex("^(?:double\\s+tap|double\\s+click)\\s+(?:on\\s+)?(?:the\\s+)?(.{1,48})$", RegexOption.IGNORE_CASE)
    private val LONG_PRESS_EN_REGEX = Regex("^(?:long\\s+press|hold)\\s+(?:on\\s+)?(?:the\\s+)?(.{1,48})$", RegexOption.IGNORE_CASE)
    private val TAP_LABEL_EN_REGEX = Regex("^(?:tap|click|press|hit|select)\\s+(?:on\\s+)?(?:the\\s+)?(.{1,48})$", RegexOption.IGNORE_CASE)
    private val TYPE_SUBMIT_EN_REGEX = Regex("^(?:type|write|enter)\\s+(.+?)\\s+(?:and\\s+)?(?:press\\s+enter|submit|search)$", RegexOption.IGNORE_CASE)
    private val TYPE_ONLY_EN_REGEX = Regex("^(?:type|write|enter)\\s+(.+)$", RegexOption.IGNORE_CASE)

    // Hinglish regexes (Roman Hindi + mixed English/Hindi)
    private val OPEN_APP_HINGLISH_SUFFIX_REGEX = Regex("^(?:mera\\s+|meri\\s+)?(.{1,40}?)\\s+(?:app\\s+)?(?:kholo|khol\\s*do|khol\\s*de|kholdo|kholde|kholna|kholiye|kholiyega|khol|open\\s+karo|open\\s+kar\\s*do|open\\s+kar\\s*de|open\\s+kardo|open\\s+krdo|open\\s+karna|open\\s+kar|open\\s+kr|start\\s+karo|launch\\s+karo)$", RegexOption.IGNORE_CASE)
    private val OPEN_APP_HINGLISH_PREFIX_REGEX = Regex("^(?:kholo|khol\\s*do|khol\\s*de|kholdo|kholde|open\\s+karo|open\\s+kardo|open\\s+krdo)\\s+(?:mera\\s+|meri\\s+)?(.{1,40})$", RegexOption.IGNORE_CASE)
    private val DOUBLE_TAP_HINGLISH_REGEX = Regex("^(.{1,48}?)\\s+(?:par|pe|per|ko)\\s+(?:double\\s+tap|double\\s+click)(?:\\s+(?:karo|kar\\s*do|kardo|kar))?$", RegexOption.IGNORE_CASE)
    private val LONG_PRESS_HINGLISH_REGEX = Regex("^(.{1,48}?)\\s+(?:(?:ko|par|pe|per)\\s+(?:hold|long\\s+press)(?:\\s+(?:karo|kar\\s*do|kardo|karke\\s+rakho))?)$", RegexOption.IGNORE_CASE)
    private val TAP_HINGLISH_REGEX = Regex("^(.{1,48}?)\\s+(?:(?:par|pe|per|ko)\\s+(?:click|tap|press|select)(?:\\s+(?:karo|kar\\s*do|kardo|kar|kr|krdo))?|(?:par|pe|per|ko)\\s+(?:dabao|daba\\s*do|dabado|daba\\s*de)|(?:dabao|daba\\s*do|dabado)|select\\s+(?:karo|kardo|kar\\s*do))$", RegexOption.IGNORE_CASE)
    private val TYPE_HINGLISH_SUBMIT_REGEX = Regex("^(?:likho|likh\\s*do|likh\\s*de|likhdo|likhde|likh|type\\s+karo|type\\s+kar\\s*do|type\\s+kardo|type\\s+kar|type\\s+krdo|type\\s+kr)\\s+(.+?)\\s+(?:aur\\s+)?(?:enter\\s+(?:dabao|daba\\s*do|karo)|submit\\s+karo|search\\s+karo|bhej\\s*do|bhejo)$", RegexOption.IGNORE_CASE)
    private val TYPE_HINGLISH_PREFIX_REGEX = Regex("^(?:likho|likh\\s*do|likh\\s*de|likhdo|likhde|likh|type\\s+karo|type\\s+kar\\s*do|type\\s+kardo|type\\s+kar|type\\s+krdo|type\\s+kr)\\s+(.+)$", RegexOption.IGNORE_CASE)

    // Hindi (Devanagari) regexes
    private val OPEN_APP_HI_SUFFIX_REGEX = Regex("^(?:मेरा\\s+|मेरी\\s+)?(.{1,40}?)\\s+(?:ऐप\\s+)?(?:खोलो|खोल\\s*दो|खोल\\s*दे|खोलना|खोलिए|ओपन\\s+करो|ओपन\\s+कर\\s*दो|शुरू\\s+करो|स्टार्ट\\s+करो)$")
    private val OPEN_APP_HI_PREFIX_REGEX = Regex("^(?:खोलो|खोल\\s*दो|ओपन\\s+करो)\\s+(?:मेरा\\s+|मेरी\\s+)?(.{1,40})$")
    private val DOUBLE_TAP_HI_REGEX = Regex("^(.{1,48}?)\\s+(?:पर|पे)\\s+(?:डबल\\s+टैप|डबल\\s+क्लिक)(?:\\s+(?:करो|कर\\s*दो))?$")
    private val LONG_PRESS_HI_REGEX = Regex("^(.{1,48}?)\\s+(?:को|पर|पे)\\s+(?:होल्ड\\s+(?:करो|कर\\s*दो|करके\\s+रखो)|दबाकर\\s+रखो|लॉन्ग\\s+प्रेस\\s+(?:करो|कर\\s*दो))$")
    private val TAP_HI_REGEX = Regex("^(.{1,48}?)\\s+(?:(?:पर|पे)\\s+(?:क्लिक|टैप|प्रेस|सेलेक्ट)(?:\\s+(?:करो|कर\\s*दो|कर))?|(?:पर|पे)\\s+(?:दबाओ|दबा\\s*दो)|(?:दबाओ|दबा\\s*दो)|चुनो|सेलेक्ट\\s+(?:करो|कर\\s*दो))$")
    private val TYPE_HI_SUBMIT_REGEX = Regex("^(?:लिखो|लिख\\s*दो|टाइप\\s+करो|टाइप\\s+कर\\s*दो)\\s+(.+?)\\s+(?:और\\s+)?(?:एंटर\\s+(?:दबाओ|करो)|सबमिट\\s+करो|सर्च\\s+करो|भेज\\s*दो|भेजो)$")
    private val TYPE_HI_PREFIX_REGEX = Regex("^(?:लिखो|लिख\\s*दो|टाइप\\s+करो|टाइप\\s+कर\\s*दो)\\s+(.+)$")

    private val TRAILING_UI_NOUN_REGEX = Regex("\\s+(?:button|icon|बटन|आइकन)$", RegexOption.IGNORE_CASE)

    // Unquoted typing instructions that refer to an app/target/composition instead of literal text
    private val META_TYPING_REGEX = Regex(
        "^(?:(?:a|an|the|my|some|ek|एक)\\s+)?(?:(?:whatsapp|instagram|insta|telegram|sms|text|email|mail|chat|dm|reply|youtube|व्हाट्सएप|इंस्टाग्राम|यूट्यूब|टेलीग्राम|ईमेल)\\s+)?(?:message|msg|mgs|messages|text|reply|email|mail|note|comment|post|something|anything|मैसेज|संदेश|ईमेल|नोट|कमेंट|पोस्ट|कुछ)\\b|\\bfor\\s+me\\s*$|\\b(?:mere\\s+liye|मेरे\\s+लिए)\\s*$|\\b(?:in|on|into|mein|me|par|pe|में|पर|पे)\\s+(?:whatsapp|youtube|instagram|insta|telegram|chrome|gmail|messages|sms|chat|search|box|field|bar|व्हाट्सएप|यूट्यूब|इंस्टाग्राम|टेलीग्राम|क्रोम|जीमेल|सर्च|बॉक्स)\\b|\\bsaying\\b|\\b(?:likh\\s*kar|likhke|लिखकर)\\b",
        RegexOption.IGNORE_CASE
    )

    private val NON_APP_OPEN_TARGETS = setOf(
        "notifications", "notification", "quick settings", "recents", "recent apps",
        "home", "home screen", "recent", "app switcher",
        "नोटिफिकेशन", "नोटिफिकेशन्स", "क्विक सेटिंग्स", "रीसेंट ऐप्स", "रीसेंट", "होम", "होम स्क्रीन"
    )

    private val STOP_COMMANDS = setOf(
        "stop", "cancel", "halt", "abort", "never mind", "nevermind",
        "ruko", "ruk jao", "ruk ja", "rok do", "roko", "rehne do", "rahne do",
        "chhod do", "chhodo", "cancel karo", "stop karo", "radd karo", "mat karo",
        "रुको", "रुक जाओ", "रुक जा", "रोक दो", "रोको", "रहने दो",
        "छोड़ दो", "छोडो", "रद्द करो", "कैंसल", "कैंसल करो", "स्टॉप", "मत करो"
    )

    private val BACK_COMMANDS = setOf(
        "back", "go back", "navigate back",
        "wapas", "vapas", "wapas jao", "vapas jao", "wapas chalo", "wapas aao", "peeche", "piche", "pichhe",
        "peeche jao", "piche jao", "pichhe jao", "peeche chalo", "piche chalo", "peeche aao", "piche aao",
        "back jao", "back karo", "back kar", "back kar do", "back kardo", "back karle", "back chalo", "ek step peeche",
        "वापस", "वापस जाओ", "वापस चलो", "वापस आओ", "पीछे", "पीछे जाओ", "पीछे चलो", "पीछे आओ", "एक कदम पीछे", "बैक", "बैक जाओ", "बैक करो"
    )

    private val HOME_COMMANDS = setOf(
        "home", "go home", "home screen", "close app", "close this", "minimize", "minimize app",
        "home jao", "home pe jao", "home par jao", "home screen pe jao", "home screen par jao",
        "home screen pe aao", "home screen kholo", "ghar jao", "bahar niklo", "bahar aao",
        "app band karo", "app band kar do", "app band kardo", "minimize karo",
        "yeh app band karo", "ye app band karo", "isko band karo", "ise band karo", "close karo",
        "होम", "होम जाओ", "होम पर जाओ", "होम स्क्रीन", "होम स्क्रीन पर जाओ", "होम स्क्रीन खोलो",
        "ऐप बंद करो", "इसे बंद करो", "इसको बंद करो", "यह ऐप बंद करो", "बाहर निकलो", "मिनिमाइज करो"
    )

    private val RECENTS_COMMANDS = setOf(
        "recents", "recent apps", "app switcher", "show recents",
        "recent apps kholo", "recent apps dikhao", "recents dikhao", "recents kholo",
        "pichle apps dikhao", "saare apps dikhao",
        "रीसेंट", "रीसेंट ऐप्स", "रीसेंट ऐप्स दिखाओ", "रीसेंट ऐप्स खोलो",
        "हाल के ऐप्स दिखाओ", "हाल के ऐप्स", "पिछले ऐप्स दिखाओ"
    )

    private val NOTIFICATIONS_COMMANDS = setOf(
        "notifications", "open notifications", "show notifications", "pull down notifications",
        "notification", "notification kholo", "notification dikhao", "notifications kholo",
        "notifications dikhao", "notification panel kholo", "notification neeche karo", "notification niche karo",
        "notification panel neeche karo", "notification panel niche karo", "notification bar kholo",
        "नोटिफिकेशन", "नोटिफिकेशन खोलो", "नोटिफिकेशन दिखाओ", "नोटिफिकेशन पैनल खोलो",
        "नोटिफिकेशन्स खोलो", "नोटिफिकेशन्स दिखाओ", "सूचनाएं दिखाओ", "सूचनाएं खोलो"
    )

    private val QUICK_SETTINGS_COMMANDS = setOf(
        "quick settings", "open quick settings",
        "quick settings kholo", "quick settings dikhao", "control panel kholo", "control center kholo",
        "क्विक सेटिंग्स", "क्विक सेटिंग्स खोलो", "क्विक सेटिंग्स दिखाओ", "कंट्रोल पैनल खोलो"
    )

    private val CLEAR_TEXT_COMMANDS = setOf(
        "clear text", "clear field", "erase text", "erase field",
        "text saaf karo", "text mitao", "text hatao", "text clear karo",
        "likha hua mitao", "likha hua hatao", "likha hua saaf karo", "sab mitao", "clear karo",
        "टेक्स्ट मिटाओ", "टेक्स्ट साफ करो", "टेक्स्ट हटाओ",
        "लिखा हुआ मिटाओ", "लिखा हुआ हटाओ", "लिखा हुआ साफ करो", "सब मिटाओ", "क्लियर करो"
    )

    private val SCROLL_DOWN_COMMANDS = setOf(
        "scroll down", "swipe up", "move down", "page down", "scroll downwards",
        "neeche scroll karo", "niche scroll karo", "scroll down karo", "scroll neeche", "scroll niche",
        "neeche scroll", "niche scroll", "neeche slide karo", "niche slide karo",
        "thoda neeche scroll karo", "thoda niche scroll karo", "neeche jao", "niche jao",
        "neeche karo", "niche karo", "neeche dekho", "niche dekho", "thoda neeche", "thoda niche", "neeche", "niche",
        "upar swipe karo", "oopar swipe karo", "page neeche karo",
        "नीचे स्क्रॉल करो", "नीचे स्क्रॉल", "थोड़ा नीचे स्क्रॉल करो", "नीचे स्लाइड करो", "नीचे जाओ", "नीचे करो", "नीचे देखो", "थोड़ा नीचे",
        "नीचे", "ऊपर स्वाइप करो", "स्क्रॉल डाउन"
    )

    private val SCROLL_UP_COMMANDS = setOf(
        "scroll up", "swipe down", "move up", "page up", "scroll upwards",
        "upar scroll karo", "oopar scroll karo", "scroll up karo", "scroll upar", "upar scroll",
        "upar slide karo", "oopar slide karo", "thoda upar scroll karo", "upar jao", "oopar jao",
        "upar karo", "oopar karo", "upar dekho", "oopar dekho", "thoda upar", "upar", "oopar", "page upar karo",
        "ऊपर स्क्रॉल करो", "ऊपर स्क्रॉल", "थोड़ा ऊपर स्क्रॉल करो", "ऊपर स्लाइड करो", "ऊपर जाओ", "ऊपर करो", "ऊपर देखो", "थोड़ा ऊपर",
        "ऊपर", "स्क्रॉल अप"
    )

    private val SCROLL_RIGHT_COMMANDS = setOf(
        "scroll right", "swipe left", "next page",
        "right scroll karo", "daye scroll karo", "daaye scroll karo", "daye jao", "daaye jao",
        "agla page", "left swipe karo",
        "दाएं स्क्रॉल करो", "दाएं जाओ", "दाएं", "दाईं ओर स्क्रॉल करो", "अगला पेज", "बाएं स्वाइप करो"
    )

    private val SCROLL_LEFT_COMMANDS = setOf(
        "scroll left", "swipe right", "previous page",
        "left scroll karo", "baye scroll karo", "baaye scroll karo", "baye jao", "baaye jao",
        "pichla page", "right swipe karo",
        "बाएं स्क्रॉल करो", "बाएं जाओ", "बाएं", "बाईं ओर स्क्रॉल करो", "पिछला पेज", "दाएं स्वाइप करो"
    )

    private val COMPOUND_CONNECTORS = listOf(
        " and ", " then ", " aur ", " fir ", " phir ", " uske baad ", " ke baad ",
        " karke ", " khol ke ", " kholke ",
        " और ", " फिर ", " उसके बाद ", " के बाद ", " करके ", " खोल के ", " खोलकर "
    )

    fun tryRouteFastNoTree(rawCommand: String, screenWidth: Int, screenHeight: Int): AgentAction? {
        val dimSnap = if (screenWidth > 0 && screenHeight > 0) {
            ScreenSnapshot(
                packageName = "",
                activityName = "",
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                nodes = emptyList()
            )
        } else {
            null
        }
        return tryRoute(rawCommand, dimSnap)
    }

    fun tryRoute(rawCommand: String, snapshot: ScreenSnapshot?): AgentAction? {
        val addressed = CommandAddressSanitizer.sanitize(rawCommand)
        if (addressed.isNicknameOnly) {
            return AgentAction.Done("nickname_only")
        }
        var cmd = addressed.command
            .replace(Regex("\\s+"), " ")
            .replace(TRAILING_PUNCT_REGEX, "")
            .trim()
        // Strip leading polite filler words once or twice (e.g. "bhai please ...")
        repeat(2) {
            cmd = cmd.replaceFirst(POLITE_PREFIX_REGEX, "").trim()
        }
        if (cmd.isEmpty()) return null

        // Preserve trailing polite tokens when typing literal unquoted text; strip them for control/nav/open/tap
        var cmdNoSuffix = cmd
        repeat(2) {
            cmdNoSuffix = cmdNoSuffix.replaceFirst(POLITE_SUFFIX_REGEX, "").trim()
        }
        val effectiveCmd = cmdNoSuffix.ifEmpty { cmd }
        val lower = effectiveCmd.lowercase()
        val rawLower = cmd.lowercase()

        // Instant stop/cancel command
        if (lower in STOP_COMMANDS) {
            return AgentAction.Done("stopped")
        }

        // Handle "type X and press enter/search" / "likho X aur search karo" / "लिखो X और सर्च करो" before compound guard
        matchTypeSubmit(cmd)?.let { return it }

        // Allow paired-quoted literal text containing "and" / "aur" / "और" / "then" (e.g., लिखो "चाय और बिस्कुट")
        matchTypeOnly(cmd, quotedOnly = true)?.let { return it }

        // Never fast-path compound multi-step commands like "open WhatsApp and go to ..." or "WhatsApp kholo aur ..."
        if (COMPOUND_CONNECTORS.any { rawLower.contains(it) }) {
            return null
        }

        // Instant global actions
        when (lower) {
            in BACK_COMMANDS -> return AgentAction.Global(GlobalActionType.BACK)
            in HOME_COMMANDS -> return AgentAction.Global(GlobalActionType.HOME)
            in RECENTS_COMMANDS -> return AgentAction.Global(GlobalActionType.RECENTS)
            in NOTIFICATIONS_COMMANDS -> return AgentAction.Global(GlobalActionType.NOTIFICATIONS)
            in QUICK_SETTINGS_COMMANDS -> return AgentAction.Global(GlobalActionType.QUICK_SETTINGS)
            in CLEAR_TEXT_COMMANDS -> return AgentAction.TypeText(text = "", clearFirst = true)
        }

        // Instant smooth swipes / scrolls
        if (snapshot != null && snapshot.screenWidth > 0 && snapshot.screenHeight > 0) {
            val cx = snapshot.screenWidth / 2
            val cy = snapshot.screenHeight / 2
            val dy = (snapshot.screenHeight * 0.30f).toInt()
            val dx = (snapshot.screenWidth * 0.34f).toInt()
            when (lower) {
                in SCROLL_DOWN_COMMANDS -> return AgentAction.Swipe(cx, cy + dy, cx, cy - dy, 320L)
                in SCROLL_UP_COMMANDS -> return AgentAction.Swipe(cx, cy - dy, cx, cy + dy, 320L)
                in SCROLL_RIGHT_COMMANDS -> return AgentAction.Swipe(cx + dx, cy, cx - dx, cy, 300L)
                in SCROLL_LEFT_COMMANDS -> return AgentAction.Swipe(cx - dx, cy, cx + dx, cy, 300L)
            }
        }

        // Instant app launch (English, Hinglish, Hindi)
        matchOpenApp(effectiveCmd)?.let { app ->
            if (app.lowercase() !in NON_APP_OPEN_TARGETS) {
                return AgentAction.OpenApp(app)
            }
        }

        // Instant direct typing into currently focused field (skip meta/target-app instructions so LLM handles them)
        matchTypeOnly(cmd, quotedOnly = false)?.let { return it }

        // Instant double-tap
        if (snapshot != null && snapshot.nodes.isNotEmpty()) {
            matchTarget(effectiveCmd, DOUBLE_TAP_EN_REGEX, DOUBLE_TAP_HINGLISH_REGEX, DOUBLE_TAP_HI_REGEX)?.let { rawLabel ->
                val query = stripUiNounSuffix(rawLabel)
                findBestNode(query, snapshot)?.let { match ->
                    return AgentAction.DoubleTap(
                        x = match.bounds.centerX,
                        y = match.bounds.centerY,
                        targetLabel = match.bestLabel,
                        packageName = match.packageName
                    )
                }
            }

            // Instant long-press
            matchTarget(effectiveCmd, LONG_PRESS_EN_REGEX, LONG_PRESS_HINGLISH_REGEX, LONG_PRESS_HI_REGEX)?.let { rawLabel ->
                val query = stripUiNounSuffix(rawLabel)
                findBestNode(query, snapshot)?.let { match ->
                    return AgentAction.LongPress(
                        x = match.bounds.centerX,
                        y = match.bounds.centerY,
                        targetLabel = match.bestLabel,
                        packageName = match.packageName
                    )
                }
            }

            // Instant tap matching visible UI node label
            matchTarget(effectiveCmd, TAP_LABEL_EN_REGEX, TAP_HINGLISH_REGEX, TAP_HI_REGEX)?.let { rawLabel ->
                val query = stripUiNounSuffix(rawLabel)
                findBestNode(query, snapshot)?.let { match ->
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

    private val IN_APP_OPEN_REJECT_REGEX = Regex(
        "\\b(?:mein|me|par|pe|ki|ka|ke|ko|tab|tabs|chat|chats|inbox|profile|video|videos|photo|picture|image|link|reel|reels|shorts|search|menu|box|field|bar|comment|comments|story|first|second|third|last|next|previous|playlist|channel|episode|result|results|article|page|folder|wala|wali|wale|pehla|pehli|dusra|dusri|teesra|wifi|wi-fi|bluetooth|hotspot|torch|flashlight)\\b|(?:^|\\s)(?:में|पर|पे|की|का|के|को|टैब|चैट|वीडियो|सर्च|मेनू|बॉक्स|वाला|वाली|पहला|पहली|दूसरा|दूसरी|वाईफाई|ब्लूटूथ|हॉटस्पॉट|टॉर्च)(?:\\s|$)",
        RegexOption.IGNORE_CASE
    )

    private fun matchOpenApp(cmd: String): String? {
        val candidates = listOf(
            OPEN_APP_EN_REGEX,
            OPEN_APP_HINGLISH_SUFFIX_REGEX,
            OPEN_APP_HINGLISH_PREFIX_REGEX,
            OPEN_APP_HI_SUFFIX_REGEX,
            OPEN_APP_HI_PREFIX_REGEX
        )
        for (regex in candidates) {
            val app = regex.matchEntire(cmd)?.groupValues?.getOrNull(1)?.trim()
            if (!app.isNullOrEmpty()) {
                if (IN_APP_OPEN_REJECT_REGEX.containsMatchIn(app)) {
                    return null
                }
                return app
            }
        }
        return null
    }

    private fun matchTarget(cmd: String, vararg regexes: Regex): String? {
        for (regex in regexes) {
            val target = regex.matchEntire(cmd)?.groupValues?.getOrNull(1)?.trim()
            if (!target.isNullOrEmpty()) return target
        }
        return null
    }

    private fun matchTypeSubmit(cmd: String): AgentAction? {
        val regexes = listOf(TYPE_SUBMIT_EN_REGEX, TYPE_HINGLISH_SUBMIT_REGEX, TYPE_HI_SUBMIT_REGEX)
        for (regex in regexes) {
            val m = regex.matchEntire(cmd) ?: continue
            val rawPayload = m.groupValues[1].trim()
            val quoted = isPairedQuoted(rawPayload)
            val text = unwrapPairedQuotes(rawPayload)
            if (text.isNotEmpty() && (quoted || !isMetaTypingInstruction(text))) {
                return AgentAction.TypeText(text = text, submitAfter = true)
            }
        }
        return null
    }

    private fun matchTypeOnly(cmd: String, quotedOnly: Boolean): AgentAction? {
        val regexes = listOf(TYPE_ONLY_EN_REGEX, TYPE_HINGLISH_PREFIX_REGEX, TYPE_HI_PREFIX_REGEX)
        for (regex in regexes) {
            val m = regex.matchEntire(cmd) ?: continue
            val rawPayload = m.groupValues[1].trim()
            val quoted = isPairedQuoted(rawPayload)
            if (quotedOnly && !quoted) continue
            val text = unwrapPairedQuotes(rawPayload)
            if (text.isNotEmpty()) {
                if (quoted || !isMetaTypingInstruction(text)) {
                    return AgentAction.TypeText(text = text)
                }
                return null
            }
        }
        return null
    }

    private fun stripUiNounSuffix(raw: String): String =
        raw.trim().replace(TRAILING_UI_NOUN_REGEX, "").trim()

    private fun isMetaTypingInstruction(payload: String): Boolean {
        return META_TYPING_REGEX.containsMatchIn(payload)
    }

    private fun isPairedQuoted(raw: String): Boolean {
        if (raw.length < 2) return false
        val q = raw.first()
        if (q != '"' && q != '\'') return false
        if (raw.last() != q) return false
        // Ensure the opening quote is not closed early (e.g. `"hello" and tap "send"`).
        return raw.indexOf(q, startIndex = 1) == raw.lastIndex
    }

    private fun unwrapPairedQuotes(raw: String): String {
        return if (isPairedQuoted(raw)) raw.substring(1, raw.length - 1) else raw
    }

    private fun findBestNode(query: String, snapshot: ScreenSnapshot) =
        if (query.isBlank()) null
        else snapshot.nodes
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
