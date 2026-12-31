package com.slidex.core.safety

/**
 * Tier 0 HARD BLOCK policy: Payment, UPI, banking, wallet, card, CVV, PIN, and checkout flows
 * are permanently blocked regardless of user settings toggles.
 */
object PaymentBlockPolicy {

    private val BLOCKED_PACKAGES = setOf(
        // Global & Indian UPI / Wallet / Payment apps
        "com.google.android.apps.nbu.paisa.user", // Google Pay (Tez)
        "com.google.android.apps.walletnfcrel",   // Google Wallet
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",                     // BHIM
        "in.amazon.mShop.android.shopping",       // checked strictly on payment keywords too
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.mobikwik_new",
        "com.freecharge.android",
        "com.dreamplug.androidapp",               // CRED
        "com.slice.pay",
        "com.jupiter.app",
        "com.fi.money",
        "com.stripe.android.dashboard",
        "com.razorpay.payments.app",
        "com.apple.pay",
        // Major Banking Apps
        "com.sbi.lotusintouch",                   // YONO SBI
        "com.sbi.SBIFreedomPlus",
        "com.snapwork.hdfc",                      // HDFC MobileBanking
        "com.csam.icici.bank.imobile",            // iMobile ICICI
        "com.axis.mobile",
        "com.msf.kbank.mobile",                   // Kotak
        "com.Version1",                           // PNB One
        "com.bankofbaroda.mconnect",
        "com.chase.sig.android",
        "com.infonow.bofa",
        "com.wf.wellsfargomobile",
        "com.citi.citimobile",
        "com.revolut.revolut",
        "com.transferwise.android",               // Wise
        // Crypto Wallets / Exchanges
        "com.coinbase.android",
        "com.binance.dev",
        "com.wallet.crypto.trustapp",
        "io.metamask",
        // Password Managers & 2FA Authenticators (never read/automate/screenshot)
        "com.agilebits.onepassword",
        "com.x8bit.bitwarden",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.azure.authenticator",
        "com.duosecurity.duomobile"
    )

    // Strict payment-only packages that cannot even be launched or tapped inside
    private val STRICT_NO_TOUCH_PACKAGES = BLOCKED_PACKAGES - setOf(
        "in.amazon.mShop.android.shopping"
    )

    private val BLOCKED_COMMAND_PATTERNS = listOf(
        // English
        Regex("\\b(pay|send\\s+money|transfer\\s+money|wire\\s+transfer|upi\\s+pin|make\\s+payment)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(checkout|place\\s+order|buy\\s+now|complete\\s+purchase|pay\\s+bill|recharge\\s+now)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(enter\\s+(card|cvv|pin|otp)|gpay|google\\s*pay|phonepe|paytm|bhim|paypal|venmo|cash\\s*app|netbanking)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(send|transfer)\\s+(\\d+|\\$|₹|rs\\.?|inr|usd|eur)\\b", RegexOption.IGNORE_CASE),
        // Hinglish (Roman Hindi)
        Regex("\\b(paise?|paisa|rupaye|rupee|rupiya|rupaiya)\\s+(bhej|bhejo|bhejdo|bhejde|transfer|daal|daalo|dalo|de\\s*do)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(transfer|bhugtan|payment)\\s+(kar|karo|kardo|karde|karna)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(bill\\s+bhar|bill\\s+bharo|recharge\\s+kar|recharge\\s+karo|order\\s+place\\s+karo|kharid\\s+lo|kharido)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(upi\\s+pin|card\\s+number|cvv|pin|otp)\\s+(daal|daalo|dalo|dal|enter|bharo)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b\\d+\\s*(?:rupaye|rupee|rupiya|rs\\.?|inr|₹)\\s*(?:bhej|bhejo|bhejdo|transfer|pay)\\b", RegexOption.IGNORE_CASE),
        // Hindi (Devanagari — avoid \b which is unreliable around combining matras)
        Regex("(?:पैसे|रुपये|रुपए|रुपया|पैसा)\\s*(?:भेज|भेजो|भेज\\s*दो|ट्रांसफर|डालो|दे\\s*दो)"),
        Regex("\\d+\\s*(?:रुपये|रुपए|रुपया|₹)\\s*(?:भेज|भेजो|भेज\\s*दो|ट्रांसफर|पे)"),
        Regex("(?:यूपीआई\\s*पिन|कार्ड\\s*नंबर|सीवीवी|ओटीपी|पिन)\\s*(?:डाल|डालो|दर्ज|एंटर|भरो)"),
        Regex("(?:भुगतान|पेमेंट|ट्रांसफर|चेकआउट|बिल\\s*भरो|रिचार्ज\\s*करो|ऑर्डर\\s*प्लेस|अभी\\s*खरीदो)"),
        Regex("(?:गूगल\\s*पे|जीपे|जी\\s*पे|फोनपे|फोन\\s*पे|पेटीएम|भीम|पेपाल|नेटबैंकिंग)")
    )

    private val EMERGENCY_CALL_PATTERNS = listOf(
        Regex("\\b(call|dial)\\s+(911|112|100|101|102|108|999)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(911|112|100|101|102|108|999)\\s+(?:par|pe|per)\\s+(?:call|dial)\\b", RegexOption.IGNORE_CASE),
        Regex("(?:911|112|100|101|102|108|999)\\s*(?:पर|पे)?\\s*(?:कॉल|डायल)"),
        Regex("(?:कॉल|डायल)\\s*(?:करो\\s*)?(?:911|112|100|101|102|108|999)(?:\\s|$)")
    )

    private val PAYMENT_SCREEN_KEYWORDS = listOf(
        "upi pin", "enter upi pin", "enter cvv", "card number", "expiry date",
        "confirm payment", "proceed to pay", "complete payment", "pay now",
        "pay ₹", "pay rs", "pay $", "pay €", "pay £", "authorize payment",
        "netbanking", "bank otp", "transfer funds", "place your order",
        "complete purchase", "in-app purchase", "1-tap buy", "subscribe now",
        "google play billing", "razorpay", "stripe checkout", "debit card", "credit card",
        // Hindi (Devanagari)
        "यूपीआई पिन", "पिन दर्ज करें", "कार्ड नंबर", "सीवीवी", "भुगतान करें",
        "भुगतान की पुष्टि", "पेमेंट करें", "ओटीपी दर्ज करें", "खाता संख्या",
        "ऑर्डर प्लेस करें", "अभी खरीदें", "पैसे भेजें", "पे नाउ"
    )

    private val PAYMENT_BUTTON_KEYWORDS = listOf(
        "pay", "pay now", "confirm pay", "proceed to pay", "send money", "transfer",
        "place order", "buy now", "complete purchase", "authorize", "verify & pay",
        "confirm & pay", "submit payment", "confirm order",
        // Hindi (Devanagari)
        "भुगतान करें", "भुगतान", "पेमेंट करें", "पे नाउ", "पैसे भेजें", "ऑर्डर करें", "अभी खरीदें"
    )

    fun isBlockedPackage(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty()) return false
        if (STRICT_NO_TOUCH_PACKAGES.any { it.lowercase() == pkg }) return true
        return UPI_PACKAGE_REGEX.containsMatchIn(pkg) ||
            pkg.contains("netbank") ||
            pkg.contains("mobilebank") ||
            pkg.contains("paytm") ||
            pkg.contains("phonepe") ||
            pkg.contains("billing") ||
            pkg.contains("keepass") ||
            pkg.contains("authenticator")
    }

    private val UPI_PACKAGE_REGEX = Regex("(?:^|[._])upi(?:[._]|app|$)")

    private fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '\u0966'..'\u096F') {
                sb.append(('0' + (ch - '\u0966')))
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun isBlockedCommand(command: String): String? {
        val clean = normalizeDigits(command.trim())
        for (regex in EMERGENCY_CALL_PATTERNS) {
            if (regex.containsMatchIn(clean)) {
                return "Emergency calls cannot be placed automatically."
            }
        }
        for (regex in BLOCKED_COMMAND_PATTERNS) {
            if (regex.containsMatchIn(clean)) {
                return "Payments and financial transactions are strictly blocked."
            }
        }
        return null
    }

    fun isPaymentScreen(packageName: String, visibleText: String): Boolean {
        if (isBlockedPackage(packageName)) return true
        val lower = visibleText.lowercase()
        // Play Store billing popup
        if (packageName.equals("com.android.vending", ignoreCase = true) &&
            (lower.contains("buy") || lower.contains("subscribe") || lower.contains("payment"))
        ) {
            return true
        }
        val hits = PAYMENT_SCREEN_KEYWORDS.count { lower.contains(it) }
        return hits >= 2 || lower.contains("enter upi pin") || lower.contains("enter cvv") || lower.contains("card number")
    }

    fun isPaymentTargetLabel(label: String): Boolean {
        val lower = label.trim().lowercase()
        if (lower.isEmpty()) return false
        if (PAYMENT_BUTTON_KEYWORDS.any { lower == it || lower.startsWith("$it ") }) return true
        return Regex("\\bpay\\s*([₹$€£]|rs\\.?|\\d)").containsMatchIn(lower)
    }
}
