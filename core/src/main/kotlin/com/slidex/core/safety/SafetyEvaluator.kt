package com.slidex.core.safety

import com.slidex.core.model.AgentAction
import com.slidex.core.model.SafetyDecision
import com.slidex.core.model.SafetySettings
import com.slidex.core.model.SafetyTier
import com.slidex.core.model.ScreenSnapshot

/**
 * Two-tier safety + Tier 0 non-bypassable payment hard-block evaluator.
 * - Tier 0: Payments / UPI / banking / card checkout -> ALWAYS BLOCKED.
 * - Tier 1: Regular navigation, taps, typing, scrolling -> AUTO EXECUTE (silent, fast).
 * - Tier 2: Sensitive non-payment actions -> User-configurable quick Confirm Overlay.
 */
object SafetyEvaluator {

    private val UNINSTALL_WORDS = listOf("uninstall", "remove app", "deactivate", "अनइंस्टॉल", "ऐप हटाएं", "निष्क्रिय करें")
    private val DELETE_WORDS = listOf(
        "delete all", "clear all", "clear data", "clear storage", "empty trash", "wipe",
        "factory reset", "erase all", "format", "delete account", "delete chat",
        "permanently delete", "delete photo", "delete file", "delete email",
        "delete message", "block contact", "report spam",
        "हटाएं", "मिटाएं", "डिलीट", "सब हटाएं", "खाता हटाएं", "चैट हटाएं", "फ़ैक्टरी रीसेट"
    )
    private val SECURITY_WORDS = listOf(
        "turn off", "disable accessibility", "revoke", "screen lock", "remove fingerprint",
        "reset network", "reset options", "developer options", "unknown apps",
        "device admin", "usb debugging", "disable play protect", "turn off location",
        "log out", "sign out", "change password", "two-factor", "2fa", "passkey",
        "recovery key", "export keys",
        "लॉग आउट", "साइन आउट", "पासवर्ड बदलें", "बंद करें", "स्क्रीन लॉक"
    )
    private val AUTH_TARGET_REGEX = Regex(
        "\\b(password|passwd|passcode|otp|verification\\s+code|security\\s+code|passkey|seed\\s+phrase|recovery\\s+phrase|private\\s+key|sign\\s+in|log\\s+in|login|enter\\s+pin|verify\\s+pin|submit\\s+pin|confirm\\s+pin|security\\s+pin|upi\\s+pin)\\b|^pin$|(?:पासवर्ड|ओटीपी|पासकोड|लॉग\\s*इन|साइन\\s*इन|पिन\\s*दर्ज|सत्यापन\\s*कोड|यूपीआई\\s*पिन)",
        RegexOption.IGNORE_CASE
    )
    private val PERMISSION_WORDS = listOf(
        "allow all", "allow while using", "while using the app", "only this time",
        "install unknown apps", "device admin", "grant permission", "allow access",
        "allow camera", "allow microphone", "allow location", "allow contacts",
        "allow sms", "allow files", "allow storage",
        "अनुमति दें", "सभी की अनुमति", "केवल इस बार", "ऐप उपयोग करते समय"
    )
    private val CALL_WORDS = setOf(
        "call", "dial", "voice call", "video call", "phone call", "place call",
        "कॉल", "कॉल करें", "डायल", "डायल करें", "वीडियो कॉल", "फ़ोन कॉल"
    )
    private val DOWNLOAD_INSTALL_WORDS = listOf(
        "install", "download", "save file", "export", "backup", "share file", "open with", "sideload",
        "इंस्टॉल", "डाउनलोड", "बैकअप", "निर्यात"
    )
    private val BLOCKED_APP_QUERIES = listOf(
        "gpay", "google pay", "phonepe", "paytm", "bhim", "paypal", "venmo",
        "cash app", "bank", "wallet", "cred", "slice",
        "1password", "bitwarden", "lastpass", "dashlane", "keepass", "authenticator", "authy",
        "जीपे", "जी पे", "गूगल पे", "फोनपे", "फोन पे", "पेटीएम", "भीम", "पेपाल",
        "बैंक", "वॉलेट", "क्रेड", "बिटवार्डन", "ऑथेंटिकेटर", "वनपासवर्ड"
    )
    private val SEND_WORDS = setOf("send", "send now", "reply & send", "भेजें", "अभी भेजें", "भेज दो")
    private val MESSAGING_PACKAGES = listOf(
        "whatsapp", "telegram", "instagram", "orca", "messenger", "snapchat",
        "discord", "mms", "messaging", "messages", "sms", "gmail", "outlook",
        "mail", "slack", "teams", "signal", "viber", "line", "skype",
        "twitter", "facebook", "reddit"
    )
    private val MESSAGING_TARGET_REGEX = Regex(
        "\\b(send|message|msg|chat|reply|dm|email|mail|comment|post)\\b|(?:भेजें|मैसेज|संदेश|चैट|ईमेल|कमेंट|पोस्ट)",
        RegexOption.IGNORE_CASE
    )
    private val PUBLIC_POST_WORDS = setOf("post", "publish", "share publicly", "tweet", "upload", "पोस्ट", "पोस्ट करें", "प्रकाशित करें", "अपलोड")

    fun evaluateCommand(rawCommand: String): SafetyDecision {
        val payBlock = PaymentBlockPolicy.isBlockedCommand(rawCommand)
        if (payBlock != null) {
            return SafetyDecision(SafetyTier.TIER_0_HARD_BLOCK, payBlock, "Payment Blocked")
        }
        return SafetyDecision(SafetyTier.TIER_1_AUTO, "command_allowed")
    }

    fun evaluateAction(
        action: AgentAction,
        snapshot: ScreenSnapshot?,
        settings: SafetySettings
    ): SafetyDecision {
        val currentPkg = snapshot?.packageName.orEmpty()
        val screenText = snapshot?.combinedVisibleText().orEmpty()

        // Tier 0: Hard-block inside payment, banking, password-manager, or 2FA vault apps
        if (action is AgentAction.OpenApp) {
            val q = action.appQuery.lowercase()
            if (BLOCKED_APP_QUERIES.any { q.contains(it) }) {
                return SafetyDecision(
                    SafetyTier.TIER_0_HARD_BLOCK,
                    "Payment, banking, and vault apps cannot be automated.",
                    action.appQuery
                )
            }
        }

        if (PaymentBlockPolicy.isBlockedPackage(currentPkg)) {
            return SafetyDecision(
                SafetyTier.TIER_0_HARD_BLOCK,
                "Private financial or vault screen detected. Automation paused.",
                currentPkg
            )
        }

        if (PaymentBlockPolicy.isPaymentScreen(currentPkg, screenText)) {
            if (action is AgentAction.Tap || action is AgentAction.DoubleTap ||
                action is AgentAction.LongPress || action is AgentAction.TypeText
            ) {
                return SafetyDecision(
                    SafetyTier.TIER_0_HARD_BLOCK,
                    "Checkout/payment screen detected. Please complete payments manually.",
                    "Payment Screen"
                )
            }
        }

        // Specific target check on Tap / DoubleTap / LongPress / TypeText
        val targetLabel = when (action) {
            is AgentAction.Tap -> action.targetLabel
            is AgentAction.DoubleTap -> action.targetLabel
            is AgentAction.LongPress -> action.targetLabel
            is AgentAction.TypeText -> action.targetLabel
            else -> ""
        }.trim().lowercase()

        val targetPkg = when (action) {
            is AgentAction.Tap -> action.packageName
            is AgentAction.DoubleTap -> action.packageName
            is AgentAction.LongPress -> action.packageName
            else -> ""
        }

        if (PaymentBlockPolicy.isBlockedPackage(targetPkg) || PaymentBlockPolicy.isPaymentTargetLabel(targetLabel)) {
            return SafetyDecision(
                SafetyTier.TIER_0_HARD_BLOCK,
                "Payment action blocked by Tier-0 safety policy.",
                targetLabel
            )
        }

        // Tier 2: Configurable sensitive non-payment confirmations
        val isPermissionPkg = currentPkg.contains("permissioncontroller", ignoreCase = true) ||
            currentPkg.contains("packageinstaller", ignoreCase = true)
        val isSettingsPkg = currentPkg.contains("settings", ignoreCase = true)
        val isDialerPkg = currentPkg.contains("dialer", ignoreCase = true) ||
            currentPkg.contains("telecom", ignoreCase = true) ||
            currentPkg.contains("incallui", ignoreCase = true) ||
            currentPkg.contains("contacts", ignoreCase = true)

        if (action is AgentAction.TypeText && settings.confirmSensitiveAuth) {
            val looksAuth = AUTH_TARGET_REGEX.containsMatchIn(targetLabel) ||
                (snapshot?.nodes?.any { n ->
                    n.isSensitive &&
                        action.x != null && action.y != null &&
                        action.x in n.bounds.left..n.bounds.right &&
                        action.y in n.bounds.top..n.bounds.bottom
                } == true) ||
                (snapshot?.hasSensitiveInput == true && targetLabel.isEmpty() && action.x == null && action.y == null)
            if (looksAuth) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm entering password, OTP, or login info", targetLabel.ifEmpty { "Sensitive field" })
            }
        }

        if (targetLabel.isNotEmpty() &&
            (action is AgentAction.Tap || action is AgentAction.DoubleTap || action is AgentAction.LongPress)
        ) {
            if (settings.confirmSensitiveAuth && AUTH_TARGET_REGEX.containsMatchIn(targetLabel)) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm authentication / credential action", targetLabel)
            }
            if (settings.confirmUninstall && UNINSTALL_WORDS.any { targetLabel.contains(it) }) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm app uninstall/removal", targetLabel)
            }
            if (settings.confirmDelete && DELETE_WORDS.any { targetLabel.contains(it) }) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm destructive deletion/reset", targetLabel)
            }
            if (settings.confirmSecurityChanges && SECURITY_WORDS.any { targetLabel.contains(it) } &&
                (isSettingsPkg || targetLabel.contains("log out") || targetLabel.contains("sign out") || targetLabel.contains("password") || targetLabel.contains("2fa") || targetLabel.contains("two-factor") || targetLabel.contains("passkey") || targetLabel.contains("recovery key"))
            ) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm security or system setting change", targetLabel)
            }
            if (settings.confirmPermissions && (PERMISSION_WORDS.any { targetLabel.contains(it) } || (isPermissionPkg && (targetLabel == "allow" || targetLabel == "grant" || targetLabel == "ok")))) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm granting app permission", targetLabel)
            }
            if (settings.confirmCalls && (CALL_WORDS.contains(targetLabel) || targetLabel.startsWith("call ") || (isDialerPkg && targetLabel.contains("dial")))) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm placing phone call", targetLabel)
            }
            if (settings.confirmDownloadsAndInstalls && (DOWNLOAD_INSTALL_WORDS.any { targetLabel == it || targetLabel.startsWith("$it ") } || (isPermissionPkg && targetLabel.contains("install")))) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm install, download, or file export", targetLabel)
            }
            if (settings.confirmSendMessage &&
                (SEND_WORDS.contains(targetLabel) || (targetLabel == "submit" && isMessagingContext(currentPkg, targetLabel, snapshot)))
            ) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm sending this message", targetLabel)
            }
            if (settings.confirmPublicPost && PUBLIC_POST_WORDS.contains(targetLabel)) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm publishing this post", targetLabel)
            }
        }

        if (action is AgentAction.TypeText &&
            action.submitAfter &&
            settings.confirmSendMessage &&
            isMessagingContext(currentPkg, targetLabel, snapshot)
        ) {
            return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm submitting typed message", action.text.take(40))
        }

        return SafetyDecision(SafetyTier.TIER_1_AUTO, "safe_auto")
    }

    private fun isMessagingContext(
        currentPkg: String,
        targetLabel: String,
        snapshot: ScreenSnapshot?
    ): Boolean {
        if (targetLabel.contains("search")) return false
        val pkgLower = currentPkg.lowercase()
        if (MESSAGING_PACKAGES.any { pkgLower.contains(it) }) return true
        if (MESSAGING_TARGET_REGEX.containsMatchIn(targetLabel)) return true
        val hasSendButton = snapshot?.nodes?.any { n ->
            n.clickable && n.bestLabel.lowercase() in SEND_WORDS
        } == true
        return hasSendButton
    }
}
