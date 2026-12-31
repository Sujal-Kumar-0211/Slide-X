package com.slidex.core.language

/**
 * Strips affectionate opening address / nickname calls for "Slide-X"
 * (e.g., "Hey Slide-X", "Yo Slide-X", "Oye Slide-X", "Suno Slide-X", "हे स्लाइड एक्स")
 * so:
 * 1. Saying only the nickname/greeting triggers zero screen reaction ([isNicknameOnly] = true).
 * 2. Saying it at the start of a command runs only the actual command cleanly.
 * 3. Direct target-app commands like "Slide-X kholo" or "Slide-X band karo" stay intact.
 */
object CommandAddressSanitizer {

    data class SanitizeResult(
        val command: String,
        val hadNicknamePrefix: Boolean,
        val isNicknameOnly: Boolean
    )

    private val GREETING_PREFIX_WORDS = setOf(
        // English greetings & affectionate address words
        "hey", "yo", "hi", "hii", "hiii", "hello", "helo", "hallo",
        "ok", "okay", "listen", "excuse", "pardon",
        "dear", "sweet", "sweetie", "cutie", "cute", "little", "good",
        "my", "buddy", "bro", "brother", "pal", "mate", "man", "dude",
        "boss", "chief", "hero", "king", "queen", "baby", "babe", "pookie",
        "friend", "please", "pls",
        // Hinglish / Hindi Romanized greetings & affectionate terms
        "oye", "oy", "are", "arey", "arre", "abe", "suno", "sun", "suniye",
        "bhai", "bhaiya", "bhaijaan", "yaar", "yar", "dost",
        "mera", "meri", "mere", "pyare", "pyaare", "pyaari", "pyari",
        "babu", "jaan", "shona", "chotu", "kripya", "kripaya", "zara", "jara",
        // Hindi Devanagari
        "हे", "यो", "हाय", "हेलो", "हैलो", "ओके", "ओए", "अरे",
        "सुनो", "सुनिए", "भाई", "भैया", "यार", "दोस्त", "बॉस", "हीरो",
        "प्यारे", "मेरे", "मेरा", "मेरी", "कृपया", "ज़रा", "जरा", "बाबू", "जान", "प्लीज"
    )

    private val TRAILING_CALL_FILLERS = setOf(
        "bhai", "bhaiya", "bro", "yaar", "yar", "dost", "buddy", "boss",
        "ji", "na", "please", "pls", "zara", "jara", "suno", "listen",
        "baby", "babe", "babu", "jaan", "shona", "dear", "sweetie", "cutie", "pookie",
        "hero", "king", "queen",
        "भाई", "भैया", "यार", "दोस्त", "जी", "ना", "ज़रा", "जरा", "सुनो", "प्लीज", "बाबू", "जान"
    )

    // Preserve bare "Slide-X ..." when Slide-X itself is the object of an app/service action.
    private val BARE_APP_OBJECT_FOLLOWERS = setOf(
        "app", "application", "kholo", "khol", "kholdo", "kholde", "kholna", "open", "launch", "start",
        "band", "close", "stop", "exit", "uninstall", "settings", "setting", "info", "chalu", "chalao",
        "ko", "par", "pe", "per", "mein", "me", "ka", "ki", "ke", "se", "wala", "wali",
        "ऐप", "खोलो", "खोल", "बंद", "रोको", "को", "पर", "में", "का", "की", "के", "से", "वाला", "वाली"
    )

    private val LEADING_PUNCT_REGEX = Regex("^[\\s,;:.!?।॥\\-–—\"'()\\[\\]]+")
    private val TRAILING_PUNCT_REGEX = Regex("[\\s,;:.!?।॥\\-–—\"'()\\[\\]]+$")

    private val SLIDE_X_TOKEN_REGEX = Regex(
        "^(?:(?:slide|slight)(?:[\\s._-]+|\\b)(?:x|ex|eggs)|slidex|स्लाइड[\\s._-]*एक्स|स्लाइडएक्स)(?:[\\s,;:.!?।॥\\-–—]+(.*))?$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val NEXT_WORD_REGEX = Regex(
        "^([^\\s,;:.!?।॥\\-–—\"'()\\[\\]]+)(?:([\\s,;:.!?।॥\\-–—]+)(.*))?$",
        RegexOption.DOT_MATCHES_ALL
    )

    fun sanitize(rawInput: String): SanitizeResult {
        var current = rawInput.trim().replace(Regex("\\s+"), " ")
        if (current.isEmpty()) {
            return SanitizeResult(command = "", hadNicknamePrefix = false, isNicknameOnly = false)
        }

        var hadPrefix = false
        repeat(3) {
            val trimmed = current.replace(LEADING_PUNCT_REGEX, "")
            val strippedOnce = stripOneLeadingAddress(trimmed) ?: return@repeat
            hadPrefix = true
            current = strippedOnce.trim()
        }

        if (!hadPrefix) {
            return SanitizeResult(command = current, hadNicknamePrefix = false, isNicknameOnly = false)
        }

        val finalCmd = current.replace(LEADING_PUNCT_REGEX, "").trim()
        if (finalCmd.isEmpty()) {
            return SanitizeResult(command = "", hadNicknamePrefix = true, isNicknameOnly = true)
        }

        val tokensOnly = finalCmd.replace(TRAILING_PUNCT_REGEX, "")
            .lowercase()
            .split(Regex("[\\s,;:.!?।॥]+"))
            .filter { it.isNotEmpty() }
        if (tokensOnly.isNotEmpty() &&
            tokensOnly.size <= 3 &&
            tokensOnly.all { it in TRAILING_CALL_FILLERS || it in GREETING_PREFIX_WORDS }
        ) {
            return SanitizeResult(command = "", hadNicknamePrefix = true, isNicknameOnly = true)
        }

        return SanitizeResult(command = finalCmd, hadNicknamePrefix = true, isNicknameOnly = false)
    }

    private fun stripOneLeadingAddress(input: String): String? {
        if (input.isEmpty()) return null

        SLIDE_X_TOKEN_REGEX.matchEntire(input)?.let { m ->
            val rest = m.groupValues[1].trim()
            if (rest.isEmpty()) return ""
            val firstWord = NEXT_WORD_REGEX.matchEntire(rest)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
            if (firstWord in BARE_APP_OBJECT_FOLLOWERS) {
                return null
            }
            return rest
        }

        var cursor = input
        for (i in 0 until 4) {
            val wm = NEXT_WORD_REGEX.matchEntire(cursor) ?: return null
            val word = wm.groupValues[1].lowercase()
            val rest = wm.groupValues[3].replace(LEADING_PUNCT_REGEX, "")
            if (word !in GREETING_PREFIX_WORDS || rest.isEmpty()) return null
            SLIDE_X_TOKEN_REGEX.matchEntire(rest)?.let { sm ->
                return sm.groupValues[1].trim()
            }
            cursor = rest
        }
        return null
    }
}
