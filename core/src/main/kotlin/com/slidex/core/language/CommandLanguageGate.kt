package com.slidex.core.language

/**
 * Ultra-fast (<0.2ms) offline command language gate supporting:
 * - English (Latin script)
 * - Hindi (Devanagari script)
 * - Hinglish (Romanized Hindi or mixed English + Hindi in Latin/Devanagari)
 *
 * Silently rejects unsupported scripts (e.g., Arabic, Cyrillic, CJK) and clearly
 * unsupported Latin-script languages (e.g., Spanish, French, German, Italian, Indonesian, Turkish).
 * Remember to keep ZERO overlap between [OTHER_FOREIGN_LATIN_MARKERS] and
 * ([ENGLISH_CORE_WORDS] union [HINGLISH_CORE_WORDS]).
 */
object CommandLanguageGate {

    private val OTHER_FOREIGN_LATIN_MARKERS = setOf(
        // Spanish / Portuguese (excluding Hinglish/English collisions like "baja", "par", "se", "de", "me", "do", "lo", "todo")
        "abre", "abrir", "cerrar", "cierra", "escribe", "escribir", "enviar", "envia", "hola",
        "por", "favor", "como", "gracias", "donde", "para", "con", "este", "esta", "estas",
        "esto", "eso", "pero", "vamos", "sube", "volver", "atras", "aqui", "mucho",
        "quiero", "pantalla", "los", "las",
        // French (excluding Hinglish collision "pas")
        "ouvre", "ouvrir", "ferme", "ecris", "envoyer", "envoie", "bonjour", "merci", "avec",
        "pour", "dans", "mon", "ton", "sur", "est", "une", "des", "les", "que", "parametres",
        "vous", "nous", "cette", "mais",
        // German (excluding Hinglish collisions "mein", "der", "das")
        "oeffne", "oeffnen", "schliesse", "schreib", "sende", "hallo", "danke", "bitte", "nicht",
        "und", "oder", "aber", "nach", "von", "auf", "dein", "wie", "ich", "ist",
        // Italian
        "apri", "chiudi", "scrivi", "invia", "ciao", "grazie", "prego", "dove",
        // Indonesian
        "buka", "tutup", "tulis", "kirim", "tolong", "terima", "kasih", "tidak", "yang", "dan",
        // Turkish
        "ac", "kapat", "yaz", "gonder", "merhaba", "lutfen", "tesekkur", "hayir", "evet"
    )

    private val HINGLISH_CORE_WORDS = setOf(
        // Command verbs & common inflections
        "khol", "kholo", "kholdo", "kholde", "kholna", "kholiye", "kholiyega", "kholke", "kholkar",
        "kar", "karo", "kardo", "karde", "kardi", "kardiya", "karle", "karlo", "kr", "krdo", "krde", "krna", "krdia",
        "karna", "karne", "kariye", "kariyega", "kijiye", "kijie", "karva", "karvao", "karwao", "karwaye", "karke", "karkar",
        "bhej", "bhejo", "bhejdo", "bhejde", "bhejdena", "bhejna", "bhejiye", "bhejiyega", "bhejke", "bhejwa",
        "likh", "likho", "likhdo", "likhde", "likhna", "likhiye", "likha", "likhunga", "likhke", "likhkar",
        "dikh", "dikha", "dikhao", "dikhaao", "dikhado", "dikhade", "dikhana", "dikhaye", "dikhaiye", "dikhaiyega", "dikhla",
        "dekh", "dekho", "dekhlo", "dekhle", "dekhna", "dekhunga", "dekhenge",
        "daba", "dabao", "dabado", "dabade", "dabana", "dabaiye", "dabake",
        "chal", "chalo", "chala", "chla", "chalao", "chalaao", "chalaa", "chalado", "chalade", "chalana", "chalaiye", "chalu", "chaalu",
        "band", "bandh", "bnd",
        "baja", "bajao", "bajaao", "bajado", "bja",
        "ruk", "ruko", "rukja", "rukjao", "rukna", "rok", "roko", "rokdo", "rokde", "rokna",
        "chhod", "chhodo", "chhoddo", "chhodna", "rehne", "rahne",
        "ja", "jao", "jaao", "jana", "jaana", "jaunga", "jaungi", "jayenge",
        "aa", "aao", "aaja", "aajao", "aana", "aaya", "aayi", "aaye",
        "le", "lo", "lelo", "lena", "lele", "liya", "liye",
        "dedo", "dede", "dena", "diya", "diye", "dijiye",
        "rakh", "rakho", "rakhdo", "rakhna", "rakha",
        "laga", "lga", "lagao", "lagado", "lagade", "lagana", "lagaiye",
        "hata", "hatao", "hatado", "hatade", "hatana", "hataiye",
        "mita", "mitao", "mitado", "mitana", "saaf", "saf",
        "badha", "badhao", "badhaao", "badhado", "badhana", "ghata", "ghatao", "ghataao", "ghatado",
        "badal", "badlo", "badaldo", "badalna",
        "dhund", "dhundo", "dhoond", "dhoondo", "dhundho", "dhoondh", "khoj", "khojo", "talash",
        "kheench", "kheencho", "khicho", "khich", "khisko", "khiskao", "sarkao", "sarka", "ghumao", "ghuma", "palat", "palto",
        "padh", "padho", "padhle", "padhlo", "padhna", "padhdo",
        "sun", "suno", "sunlo", "sunle", "sunna", "sunao", "sunaiye",
        "bol", "bolo", "bolde", "bolna", "boldo", "bolunga",
        "bata", "batao", "batado", "batade", "btado", "batana", "bataiye", "batayiye",
        "samajh", "samjho", "samjha", "samjhao", "samjh", "samajhna",
        "puch", "poocho", "pucho", "pooch",
        "ban", "bano", "bana", "banao", "banado", "banana",
        "jod", "jodo", "jodna", "kaat", "kaato", "kato", "tod", "todo",
        "shuru", "suru", "khatam", "khtm", "poora", "pura", "aadha", "adha",
        "jala", "jalao", "jalado", "bujha", "bujhao",
        "utha", "uthao", "uthado", "gira", "girao",
        "nikal", "nikalo", "niklo", "bhagao", "pakad", "pakdo", "mangwa", "mangwao",
        "mila", "mil", "mile", "milo", "radd", "nirast",
        "bhar", "bharo", "bhardo", "daal", "daalo", "dalo", "dal",
        "karunga", "karungi", "karenge", "bhejenge", "bhejunga", "dekhunga",
        // Directions, positions & ordinals
        "wapas", "vapas", "waapas", "peeche", "piche", "pichhe", "pichla", "pichli", "pichle",
        "aage", "age", "agla", "agli", "agle",
        "upar", "oopar", "upr", "neeche", "niche", "nichey", "nicche",
        "baye", "bayen", "baaye", "baayein", "daye", "dayen", "daaye", "daayein",
        "seedha", "sidha", "seedhe", "sidhe", "ulta", "ulte", "andar", "bahar", "beech", "paas", "pas", "door", "dur",
        "saamne", "samne", "baju", "baaju", "bagal", "taraf", "kona", "kone",
        "pehla", "pahla", "pehli", "pahli", "pehle", "pahle",
        "dusra", "doosra", "dusri", "doosri", "dusre", "doosre",
        "teesra", "tisra", "teesri", "tisri", "chautha", "chotha", "chauthi", "paanchva", "panchva", "paanchvi",
        "aakhiri", "akhiri", "aakhri", "akhri",
        "yaha", "yahan", "yahaan", "idhar", "waha", "wahan", "wahaan", "udhar",
        // Pronouns, demonstratives & possessives
        "yeh", "ye", "yah", "woh", "wo", "wah",
        "isko", "ise", "usko", "use", "inko", "inhe", "inhein", "unko", "unhe", "unhein",
        "mujhe", "mujhko", "tujhe", "tujhko", "tum", "tumhe", "tumhein", "tumko",
        "hum", "ham", "hume", "humein", "humko", "aap", "aapko", "tu",
        "mera", "meri", "mere", "tera", "teri", "tere", "apna", "apni", "apne",
        "iska", "iski", "iske", "uska", "uski", "uske", "inka", "inki", "inke", "unka", "unki", "unke",
        "hamara", "hamari", "hamare", "tumhara", "tumhari", "tumhare", "aapka", "aapki", "aapke",
        "kis", "kisi", "kisiko", "kisko", "jisko", "jiska", "sabko", "sabse", "sab", "sabhi", "sara", "sare", "saare", "kuch", "kuchh", "koi",
        // Auxiliaries, grammar particles & conjunctions
        "hai", "hain", "hn", "hoon", "hu", "hun", "tha", "thi", "the",
        "ho", "hoga", "hogi", "honge", "raha", "rahi", "rahe",
        "gaya", "gayi", "gaye", "hua", "hui", "hue", "kiya", "kiye", "ki", "ka", "ke", "ko",
        "mein", "men", "mai", "par", "pe", "tak", "se", "ne", "de",
        "aur", "evam", "ya", "bhi", "toh", "nahi", "nhi", "nahin", "na", "mat",
        "haan", "han", "haa", "ji", "re", "arre", "arey", "abe",
        "kya", "kyun", "kyu", "kyo", "kyon", "kab", "kahan", "kaha", "kahaan", "kidhar",
        "kaun", "kon", "konsa", "kaunsa", "konsi", "kaunsi", "kaise", "kese", "kaisa", "kaisi", "kitna", "kitni", "kitne",
        "jab", "tab", "agar", "lekin", "magar", "parantu", "kyunki", "kyuki", "kyonki",
        "isliye", "isiliye", "phir", "fir", "ab", "abhi", "baad", "turant", "foran", "jaldi",
        "taaki", "taki", "jisse", "jaisa", "waisa", "aise", "waise", "vese", "ese",
        "har", "hamesha", "kabhi", "bina", "saath", "sath", "wala", "wali", "wale", "waala", "waali", "waale",
        // Qualifiers, greetings & colloquial words
        "accha", "acha", "achha", "theek", "thik", "sahi", "galat", "badiya", "badhiya", "mast", "shandar",
        "bohot", "bahut", "bahot", "bht", "bilkul", "ekdum", "ekdam", "thoda", "thodi", "thode", "sirf", "bas",
        "zyada", "jyada", "jada", "kam", "kum", "tez", "tej", "dheere", "dhire",
        "chahiye", "chaiye", "chahie", "zaroor", "jarur", "pakka", "shayad", "shyd", "matlab", "mtlb",
        "namaste", "namaskar", "pranam", "salaam", "salam", "shukriya", "dhanyawad", "dhanyavaad",
        "alvida", "kripya", "kripaya", "zara", "jara", "maaf", "galti",
        "oye", "pyare", "pyaare", "babu", "jaan", "shona", "helo",
        "bhai", "bhaiya", "bhaijaan", "yaar", "yar", "dost", "didi", "behen", "behan", "boss",
        "mummy", "papa", "maa", "pitaji", "beta", "beti", "madam", "maam",
        // Numbers
        "ek", "teen", "tin", "char", "chaar", "paanch", "panch", "chhe", "che",
        "saat", "sat", "aath", "ath", "nau", "das",
        // Common Hindi nouns in mobile commands
        "nayi", "naya", "naye", "purani", "purana", "purane", "chhota", "chota", "chhoti", "choti", "bada", "badi", "bade",
        "aawaz", "awaz", "avaaz", "awaaz", "roshni", "chamak", "tasveer", "tasvir", "chitra",
        "gaana", "gana", "gane", "gaane", "geet", "sangeet", "khabar", "samachar", "mausam",
        "khana", "khaana", "paani", "pani", "chai", "nashta", "ghar", "dukaan", "bazar",
        "kaam", "naam", "waqt", "samay", "din", "raat", "subah", "dopahar", "shaam",
        "aaj", "kal", "parso", "baje", "minat", "ghanta", "ghante", "haal",
        "paise", "paisa", "rupaye", "rupiya", "rupaiya", "kharid", "kharido", "kharidna", "becho", "bhugtan", "khata",
        "sawaal", "jawab", "yaad", "bhool", "duniya", "tala", "chabi", "der", "batan", "khidki",
        "sandesh", "sampark", "ghadi", "naksa", "naksha", "baat", "baatein", "cheez", "chiz", "khali", "khaali", "bhari"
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
        "quick", "panel", "menu", "next", "previous", "play", "skip", "call", "dial",
        "message", "text", "chat", "email", "mail", "note", "notes", "photo", "photos", "camera",
        "video", "music", "song", "alarm", "timer", "map", "maps", "browser", "tab", "new",
        "refresh", "reload", "zoom", "in", "out", "read", "check", "wait", "follow", "like",
        "subscribe", "download", "upload", "install", "uninstall", "add", "create", "edit",
        "rename", "move", "lock", "unlock", "screenshot", "capture", "record", "submit", "confirm",
        "ok", "okay", "yes", "no", "done", "continue", "login", "sign",
        "the", "a", "an", "to", "my", "me", "and", "or", "for", "with", "from", "at", "by",
        "of", "is", "are", "this", "that", "it", "here", "there", "please", "now", "into",
        "first", "second", "third", "last", "all", "more", "button", "icon", "link", "field",
        "box", "bar", "page", "screen", "window", "friend", "contact", "group", "number",
        "hey", "hi", "hii", "hiii", "hello", "helo", "yo", "good", "morning", "night", "what", "where", "how", "can", "could",
        "would", "should", "will", "just", "then", "also", "above", "below", "under", "over",
        "again", "twice", "once", "feed", "story", "profile", "account", "inbox", "double",
        "drop", "outline", "rectangle", "rect", "dark", "light", "mode",
        "louder", "quieter", "brighter", "dimmer", "flashlight", "torch", "airplane", "hotspot",
        "battery", "clock", "calendar", "calculator", "contacts", "files", "gallery", "reel",
        "comment", "repeat", "cut", "undo", "redo", "dismiss", "minimize", "maximize", "rotate",
        "translate", "explain", "which", "underline", "focus", "halt", "never", "mind", "abort",
        "youtube", "whatsapp", "chrome", "instagram", "insta", "gmail", "spotify", "telegram",
        "google", "playstore", "store", "upwards", "downwards", "further", "summarize",
        "i", "am", "you", "your", "yours", "we", "our", "us", "they", "their", "them",
        "he", "him", "his", "she", "her", "its", "was", "were", "be", "been", "being",
        "have", "has", "had", "do", "does", "did", "not", "but", "so", "very", "really",
        "about", "after", "before", "because", "if", "as", "than", "when", "why", "who",
        "want", "need", "going", "coming", "come", "came", "get", "got", "make", "made",
        "take", "took", "give", "gave", "know", "knew", "think", "thought", "say", "said",
        "tell", "ask", "see", "meet", "leave", "left", "stay", "keep", "begin", "finish",
        "watch", "listen", "bring", "buy", "reach", "reached", "talk", "speak", "sleep", "wake",
        "today", "tomorrow", "yesterday", "later", "soon", "early", "late", "time", "minute",
        "minutes", "hour", "hours", "afternoon", "evening", "bye", "welcome",
        "happy", "birthday", "congrats", "congratulations", "thanks", "thank", "sorry", "pls",
        "love", "miss", "busy", "free", "ready", "fine", "well", "great", "nice", "cool",
        "awesome", "sure", "maybe", "already", "still", "only", "much", "many", "some", "any",
        "office", "school", "college", "work", "food", "lunch", "dinner", "breakfast", "tea",
        "coffee", "water", "mom", "dad", "brother", "sister", "buddy", "bro", "dude", "dear",
        "sir", "guys", "everyone", "someone", "something", "anything", "nothing", "way",
        "msg", "msgs", "mgs", "dm", "sms", "messages", "chats", "emails", "videos", "shorts",
        "reels", "facebook", "fb", "wa", "yt", "net", "snapchat", "twitter", "reddit", "netflix",
        "discord", "firefox", "calling", "typing", "sending", "opening", "scrolling",
        "searching", "playing", "saying", "writing", "asking", "telling", "funny", "cute", "cat",
        "cats", "dog", "dogs", "news", "weather", "game", "games", "movie", "movies", "series",
        "main", "per", "phone", "mobile", "torch", "sound", "send", "recharge", "bill", "pay", "order",
        "wallpaper", "ringtone", "location", "gps", "dnd", "disturb", "vibration", "vibrate", "silent",
        "selfie", "snap", "status", "bio", "dp", "caption", "hashtag", "bookmark", "bookmarks",
        "playlist", "podcast", "episode", "channel", "widget", "folder", "trash", "archive",
        "pin", "unpin", "block", "report", "split", "pip", "picture", "full", "half", "resize",
        "ad", "ads", "trailer", "song", "songs", "lyrics", "album", "artist", "stories", "highlights",
        "likes", "views", "comments", "subscribers", "followers", "following", "sent", "draft",
        "spam", "starred", "unread", "history", "downloads", "theme", "font", "size", "storage",
        "cache", "ram", "saver", "charging", "network", "data", "sim", "roaming", "vpn", "sync",
        "cast", "mirror", "scan", "qr", "code", "temperature", "directions", "route", "traffic",
        "flight", "train", "bus", "cab", "cart", "checkout", "track", "delivery", "price",
        "review", "reviews", "rating", "update", "force", "permissions", "privacy", "security",
        "tabs", "incognito", "private", "slidex", "baby", "babe"
    )

    private val STRONG_COMMAND_ANCHORS = setOf(
        // English command verbs
        "open", "launch", "start", "close", "stop", "cancel", "go", "back", "home",
        "scroll", "swipe", "tap", "click", "press", "touch", "hold", "select",
        "type", "write", "enter", "search", "find", "play", "pause", "resume", "skip",
        "call", "dial", "message", "text", "send", "reply", "share", "turn", "enable",
        "disable", "toggle", "check", "show", "watch", "read", "download", "install",
        "uninstall", "delete", "clear", "copy", "paste", "set", "change", "increase", "decrease",
        // Hinglish command verbs & unmistakable Hindi grammar anchors
        "khol", "kholo", "kholdo", "kholde", "kholna", "kholiye", "kholiyega",
        "kar", "karo", "kardo", "karde", "karle", "karlo", "krdo", "krde", "karna", "kariye",
        "bhej", "bhejo", "bhejdo", "bhejde", "likh", "likho", "likhdo", "likhde",
        "dikh", "dikha", "dikhao", "dikhado", "dekh", "dekho", "dabao", "dabado",
        "chalo", "chalao", "chalaao", "chalado", "chalade", "bajao", "bajado",
        "ruko", "rukjao", "roko", "rokdo", "chhodo", "jao", "jaao", "aao", "lagao", "lagado",
        "hatao", "hatado", "mitao", "badhao", "badhaao", "ghatao", "badlo", "dhundo", "dhoondo",
        "batao", "batado", "samjhao", "sunao", "padho", "nikalo", "pakdo",
        "wapas", "peeche", "piche", "neeche", "niche", "upar", "oopar",
        "mein", "ko", "ka", "ki", "ke", "se", "hai", "hain", "aur", "bhai", "yaar"
    )

    private val LATIN_WORD_REGEX = Regex("[a-zA-Z]+")
    private val DEVANAGARI_WORD_REGEX = Regex("[\\u0900-\\u097F\\uA8E0-\\uA8FF]+")

    data class GateResult(
        val allowed: Boolean,
        val reason: String,
        val language: String = "unknown"
    )

    fun evaluate(rawCommand: String): GateResult {
        val rawTrimmed = rawCommand.trim()
        if (rawTrimmed.isEmpty()) return GateResult(false, "empty_command")

        val addressed = CommandAddressSanitizer.sanitize(rawTrimmed)
        if (addressed.isNicknameOnly) {
            return GateResult(true, "nickname_only", "en")
        }
        val trimmed = if (addressed.hadNicknamePrefix) addressed.command else rawTrimmed
        if (trimmed.isEmpty()) return GateResult(false, "empty_command")

        // Strip quoted text payloads (e.g. type "bonjour" or लिखो "hola amigo")
        // so language gating evaluates the command instruction, not a literal message string.
        val structural = stripQuotedSegments(trimmed)
        if (structural.isBlank()) return GateResult(false, "empty_command")

        // 1. Allow only Basic Latin (English/Hinglish) and Devanagari (Hindi) alphabetic scripts.
        for (ch in structural) {
            if (ch.isLetter() && !isSupportedLetter(ch)) {
                return GateResult(false, "unsupported_script")
            }
        }

        val devanagariTokens = DEVANAGARI_WORD_REGEX
            .findAll(structural)
            .map { it.value }
            .filter { tok -> tok.any { ch -> ch.isLetter() && isDevanagariLetter(ch) } }
            .toList()

        val latinTokens = LATIN_WORD_REGEX
            .findAll(structural.lowercase())
            .map { it.value }
            .filter { it.isNotEmpty() }
            .toList()

        if (devanagariTokens.isEmpty() && latinTokens.isEmpty()) {
            return GateResult(false, "no_words")
        }

        val otherForeignHits = latinTokens.count { it in OTHER_FOREIGN_LATIN_MARKERS }
        val hinglishHits = latinTokens.count { it in HINGLISH_CORE_WORDS }
        val recognizedLatinHits = latinTokens.count { it in ENGLISH_CORE_WORDS || it in HINGLISH_CORE_WORDS }

        // 2. Devanagari present -> Hindi or mixed Hinglish command
        if (devanagariTokens.isNotEmpty()) {
            val totalSupported = devanagariTokens.size + recognizedLatinHits
            if (otherForeignHits >= 1 && totalSupported < otherForeignHits * 3) {
                return GateResult(false, "unsupported_latin_language")
            }
            val lang = if (latinTokens.isNotEmpty()) "hinglish" else "hi"
            return GateResult(true, "${lang}_ok", lang)
        }

        // 3. Pure Latin input -> English or Hinglish
        if (otherForeignHits >= 1 && recognizedLatinHits < otherForeignHits * 3) {
            return GateResult(false, "unsupported_latin_language")
        }

        if (latinTokens.size >= 2 && recognizedLatinHits == 0) {
            return GateResult(false, "unrecognized_language")
        }

        if (latinTokens.size == 1 && recognizedLatinHits == 0) {
            return GateResult(false, "single_unsupported_word")
        }

        if (latinTokens.size >= 4 &&
            recognizedLatinHits.toFloat() / latinTokens.size.toFloat() < 0.30f &&
            latinTokens.none { it in STRONG_COMMAND_ANCHORS }
        ) {
            return GateResult(false, "low_supported_ratio")
        }

        val lang = if (hinglishHits > 0) "hinglish" else "en"
        return GateResult(true, "${lang}_ok", lang)
    }

    private fun isSupportedLetter(ch: Char): Boolean {
        return ch in 'a'..'z' || ch in 'A'..'Z' || isDevanagariLetter(ch)
    }

    private fun isDevanagariLetter(ch: Char): Boolean {
        return ch in '\u0900'..'\u097F' || ch in '\uA8E0'..'\uA8FF'
    }

    private fun stripQuotedSegments(input: String): String {
        // Only strip properly paired quotes so a stray apostrophe/quote never wipes the rest of the command.
        var out = Regex("\"[^\"]*\"").replace(input, " ")
        out = Regex("(?<!\\p{L})'[^']*'(?!\\p{L})").replace(out, " ")
        return out
    }
}
