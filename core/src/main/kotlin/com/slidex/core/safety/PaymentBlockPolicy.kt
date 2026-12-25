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
        "io.metamask"
    )

    // Strict payment-only packages that cannot even be launched or tapped inside
    private val STRICT_NO_TOUCH_PACKAGES = BLOCKED_PACKAGES - setOf(
        "in.amazon.mShop.android.shopping"
    )

    private val BLOCKED_COMMAND_PATTERNS = listOf(
        Regex("\\b(pay|send\\s+money|transfer\\s+money|wire\\s+transfer|upi\\s+pin|make\\s+payment)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(checkout|place\\s+order|buy\\s+now|complete\\s+purchase|pay\\s+bill|recharge\\s+now)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(enter\\s+(card|cvv|pin|otp)|gpay|google\\s*pay|phonepe|paytm|bhim|paypal|venmo|cash\\s*app|netbanking)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(send|transfer)\\s+(\\d+|\\$|₹|rs\\.?|inr|usd|eur)\\b", RegexOption.IGNORE_CASE)
    )

    private val PAYMENT_SCREEN_KEYWORDS = listOf(
        "upi pin", "enter upi pin", "enter cvv", "card number", "expiry date",
        "confirm payment", "proceed to pay", "complete payment", "pay now",
        "pay ₹", "pay rs", "pay $", "pay €", "pay £", "authorize payment",
        "netbanking", "bank otp", "transfer funds", "place your order",
        "complete purchase", "in-app purchase", "1-tap buy", "subscribe now",
        "google play billing", "razorpay", "stripe checkout", "debit card", "credit card"
    )

    private val PAYMENT_BUTTON_KEYWORDS = listOf(
        "pay", "pay now", "confirm pay", "proceed to pay", "send money", "transfer",
        "place order", "buy now", "complete purchase", "authorize", "verify & pay",
        "confirm & pay", "submit payment", "confirm order"
    )

    fun isBlockedPackage(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty()) return false
        if (STRICT_NO_TOUCH_PACKAGES.any { it.lowercase() == pkg }) return true
        return pkg.contains("upi") ||
            pkg.contains("netbank") ||
            pkg.contains("mobilebank") ||
            pkg.contains("paytm") ||
            pkg.contains("phonepe") ||
            pkg.contains("billing")
    }

    fun isBlockedCommand(command: String): String? {
        val clean = command.trim()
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
