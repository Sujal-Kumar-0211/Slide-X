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

    private val UNINSTALL_WORDS = listOf("uninstall", "remove app", "deactivate")
    private val DELETE_WORDS = listOf("delete all", "clear all", "factory reset", "erase all", "format", "delete account", "delete chat", "permanently delete")
    private val SECURITY_WORDS = listOf("turn off", "disable accessibility", "revoke", "screen lock", "remove fingerprint", "reset network", "reset options", "developer options", "unknown apps")
    private val SEND_WORDS = setOf("send", "send now", "reply & send", "submit")
    private val PUBLIC_POST_WORDS = setOf("post", "publish", "share publicly", "tweet", "upload")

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

        // Tier 0: Hard-block inside payment apps or payment screens
        if (action is AgentAction.OpenApp) {
            val q = action.appQuery.lowercase()
            if (listOf("gpay", "google pay", "phonepe", "paytm", "bhim", "paypal", "venmo", "cash app", "bank", "wallet", "cred", "slice").any { q.contains(it) }) {
                return SafetyDecision(
                    SafetyTier.TIER_0_HARD_BLOCK,
                    "Payment and banking apps cannot be automated.",
                    action.appQuery
                )
            }
        }

        if (PaymentBlockPolicy.isBlockedPackage(currentPkg)) {
            return SafetyDecision(
                SafetyTier.TIER_0_HARD_BLOCK,
                "Payment/banking screen detected. Automation paused.",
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
        if (targetLabel.isNotEmpty() &&
            (action is AgentAction.Tap || action is AgentAction.DoubleTap || action is AgentAction.LongPress)
        ) {
            if (settings.confirmUninstall && UNINSTALL_WORDS.any { targetLabel.contains(it) }) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm app uninstall/removal", targetLabel)
            }
            if (settings.confirmDelete && DELETE_WORDS.any { targetLabel.contains(it) }) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm destructive deletion/reset", targetLabel)
            }
            if (settings.confirmSecurityChanges && SECURITY_WORDS.any { targetLabel.contains(it) } &&
                currentPkg.contains("settings", ignoreCase = true)
            ) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm security or system setting change", targetLabel)
            }
            if (settings.confirmSendMessage && SEND_WORDS.contains(targetLabel)) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm sending this message", targetLabel)
            }
            if (settings.confirmPublicPost && PUBLIC_POST_WORDS.contains(targetLabel)) {
                return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm publishing this post", targetLabel)
            }
        }

        if (action is AgentAction.TypeText && action.submitAfter && settings.confirmSendMessage) {
            return SafetyDecision(SafetyTier.TIER_2_CONFIRM, "Confirm submitting typed message", action.text.take(40))
        }

        return SafetyDecision(SafetyTier.TIER_1_AUTO, "safe_auto")
    }
}
