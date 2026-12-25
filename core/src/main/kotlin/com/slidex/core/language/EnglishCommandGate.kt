package com.slidex.core.language

/**
 * Strict, ultra-fast (<0.2ms) offline English-only command gate.
 * Rejects non-Latin scripts and common Latin-script non-English (e.g., Hinglish, Spanish, French)
 * commands so non-English requests are silently ignored before any action or LLM call.
 */
object EnglishCommandGate {

    private val NON_ENGLISH_LATIN_MARKERS = setOf(
        // Hinglish / Hindi in Latin script
        "kholo", "khol", "karo", "kar", "kardo", "karna", "kaise", "kya", "nahi", "nhi",
        "mera", "meri", "mere", "bhai", "yaar", "dost", "jaao", "jao", "chalo", "chalao",
        "bhejo", "bhej", "likho", "likh", "dikhana", "dikhao", "dekho", "band", "ruk", "ruko",
        "wapas", "neeche", "upar", "aage", "peeche", "abhi", "yaha", "waha", "wala", "wali",
        "mein", "hai", "hain", "hoon", "hu", "ko", "se", "par", "pe", "aur", "matlab", "accha",
        "acha", "theek", "thik", "samjho", "batao", "sun", "suno", "kisi", "isko", "usko",
        "mujhe", "tum", "aap", "apna", "apni", "apne", "krdo", "bhi", "bohot", "bahut", "bilkul",
        "chahiye", "phir", "fir", "jab", "tab", "agar", "nahin", "kuch", "sab", "ek", "do",
        "teen", "woh", "yeh", "ye", "wo", "ho", "raha", "rahi", "rahe", "tha", "thi", "gaya",
        "mil", "bolo", "bol", "paise", "karne", "daba", "dabao", "kholdo", "bhejdo", "likhdo",
        // Spanish / Portuguese / French / German / Italian / Indonesian / Turkish common command words
        "abre", "abrir", "cerrar", "cierra", "escribe", "escribir", "enviar", "envia", "hola",
        "por", "favor", "como", "gracias", "donde", "para", "con", "este", "esta", "pero",
        "vamos", "baja", "sube", "volver", "atras", "aqui", "todo", "mucho", "quiero",
        "ouvre", "ouvrir", "ferme", "ecris", "envoyer", "envoie", "bonjour", "merci", "avec",
        "pour", "dans", "mon", "ton", "sur", "est", "pas", "une", "des", "les", "que",
        "oeffne", "oeffnen", "schliesse", "schreib", "sende", "hallo", "danke", "bitte", "nicht",
        "und", "oder", "aber", "nach", "von", "auf", "mein", "dein", "wie", "was",
        "apri", "chiudi", "scrivi", "invia", "ciao", "grazie", "prego", "dove", "come",
        "buka", "tutup", "tulis", "kirim", "tolong", "terima", "kasih", "tidak", "yang", "dan",
        "ac", "kapat", "yaz", "gonder", "merhaba", "lutfen", "tesekkur", "hayir", "evet"
    )

    private val ENGLISH_CORE_WORDS = setOf(
        "open", "close", "launch", "start", "stop", "cancel", "pause", "resume", "quit", "exit",
        "go", "back", "home", "recent", "recents", "apps", "app", "switch", "return",
        "scroll", "swipe", "drag", "slide", "up", "down", "left", "right", "top", "bottom",
        "tap", "click", "press", "touch", "hit", "hold", "long", "select", "choose", "pick",
        "type", "write", "enter", "input", "fill", "search", "find", "look", "paste", "copy",
        "clear", "delete", "remove", "erase", "send", "reply", "forward", "share", "save",
        "show", "hide", "point", "circle", "highlight", "draw", "guide", "help", "mark",
        "turn", "on", "off", "enable", "disable", "toggle", "set", "change", "mute", "unmute",
        "volume", "brightness", "wifi", "bluetooth", "settings", "notifications", "notification",
        "quick", "panel", "menu", "next", "previous", "play", "pause", "skip", "call", "dial",
        "message", "text", "chat", "email", "mail", "note", "notes", "photo", "photos", "camera",
        "video", "music", "song", "alarm", "timer", "map", "maps", "browser", "tab", "new",
        "refresh", "reload", "zoom", "in", "out", "read", "check", "wait", "follow", "like",
        "subscribe", "download", "upload", "install", "uninstall", "add", "create", "edit",
        "rename", "move", "lock", "unlock", "screenshot", "capture", "record", "submit", "confirm",
        "ok", "okay", "yes", "no", "skip", "done", "continue", "skip", "login", "sign",
        "the", "a", "an", "to", "my", "me", "and", "or", "for", "with", "from", "at", "by",
        "of", "is", "are", "this", "that", "it", "here", "there", "please", "now", "into",
        "first", "second", "third", "last", "all", "more", "button", "icon", "link", "field",
        "box", "bar", "page", "screen", "window", "friend", "contact", "group", "number",
        "hey", "hi", "hello", "good", "morning", "night", "what", "where", "how", "can", "could",
        "would", "should", "will", "just", "then", "also", "above", "below", "under", "over",
        "again", "twice", "once", "feed", "story", "profile", "account", "inbox", "double",
        "drag", "drop", "box", "outline", "rectangle", "rect", "dark", "light", "mode",
        "louder", "quieter", "brighter", "dimmer", "flashlight", "torch", "airplane", "hotspot",
        "battery", "clock", "calendar", "calculator", "contacts", "files", "gallery", "reel",
        "comment", "repeat", "cut", "undo", "redo", "dismiss", "minimize", "maximize", "rotate",
        "translate", "explain", "which", "underline", "focus", "halt", "never", "mind", "browser",
        "youtube", "whatsapp", "chrome", "instagram", "gmail", "spotify", "telegram", "maps",
        "google", "playstore", "store", "wifi", "bluetooth", "upwards", "downwards", "further",
        "read", "summarize", "share", "upwards", "downwards", "further"
    )

    data class GateResult(
        val allowed: Boolean,
        val reason: String
    )

    fun evaluate(rawCommand: String): GateResult {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return GateResult(false, "empty_command")

        // Strip quoted text payloads (e.g. type "bonjour" or type "kya haal hai")
        // so language gating evaluates the user's command instructions, not a literal message string.
        val structural = stripQuotedSegments(trimmed)
        if (structural.isBlank()) return GateResult(false, "empty_command")

        // 1. Hard reject any non-Latin alphabetic script (Devanagari, Arabic, CJK, Cyrillic, Tamil, etc.)
        for (ch in structural) {
            if (ch.isLetter() && !isBasicLatinLetter(ch)) {
                return GateResult(false, "non_latin_script")
            }
        }

        // 2. Tokenize Latin words
        val tokens = Regex("[a-zA-Z]+")
            .findAll(structural.lowercase())
            .map { it.value }
            .filter { it.length >= 1 }
            .toList()

        if (tokens.isEmpty()) return GateResult(false, "no_words")

        val foreignHits = tokens.count { it in NON_ENGLISH_LATIN_MARKERS }
        val englishHits = tokens.count { it in ENGLISH_CORE_WORDS }

        // Reject if any foreign command marker appears unless heavily outnumbered by English command words
        if (foreignHits >= 1 && englishHits < foreignHits * 3) {
            return GateResult(false, "non_english_latin")
        }

        // Reject multi-word utterances with zero recognized English command/function words
        // (allow 1-word app launch or single English verb already in ENGLISH_CORE_WORDS)
        if (tokens.size >= 2 && englishHits == 0) {
            return GateResult(false, "unrecognized_language")
        }

        // Single word must be an English command word (prevents single Hinglish words like "namaste")
        if (tokens.size == 1 && englishHits == 0) {
            return GateResult(false, "single_non_english_word")
        }

        // Check English ratio on longer commands
        if (tokens.size >= 4 && englishHits.toFloat() / tokens.size.toFloat() < 0.30f) {
            return GateResult(false, "low_english_ratio")
        }

        return GateResult(true, "english_ok")
    }

    private fun isBasicLatinLetter(ch: Char): Boolean {
        return ch in 'a'..'z' || ch in 'A'..'Z'
    }

    private fun stripQuotedSegments(input: String): String {
        // Only strip properly paired quotes so a stray apostrophe/quote never wipes the rest of the command.
        var out = Regex("\"[^\"]*\"").replace(input, " ")
        out = Regex("(?<!\\p{L})'[^']*'(?!\\p{L})").replace(out, " ")
        return out
    }
}
