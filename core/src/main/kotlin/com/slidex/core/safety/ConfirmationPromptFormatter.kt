package com.slidex.core.safety

import com.slidex.core.model.AgentAction
import com.slidex.core.model.SafetyDecision

/**
 * Produces concise, action-specific title & explanation copy for the modal
 * on-screen Allow / Deny safety confirmation popup.
 *
 * Never includes typed secret/password/OTP payloads.
 */
object ConfirmationPromptFormatter {

    data class ConfirmationCopy(
        val title: String,
        val description: String
    )

    fun format(action: AgentAction, decision: SafetyDecision): ConfirmationCopy {
        val reason = decision.reason.lowercase()
        val label = formatDisplayLabel(decision.label)
        val quotedTarget = if (label.isNotEmpty()) "\"$label\"" else "this item"

        return when {
            reason.contains("entering password") || reason.contains("otp, or login") -> {
                val field = if (label.isNotEmpty()) quotedTarget else "this sensitive field"
                ConfirmationCopy(
                    title = "Enter Login Info?",
                    description = "Slide-X wants to type into $field (password, OTP, or login info)."
                )
            }
            reason.contains("authentication") || reason.contains("credential") -> ConfirmationCopy(
                title = "Allow Sign-In?",
                description = "Slide-X wants to tap $quotedTarget, which handles sign-in, password, or OTP."
            )
            reason.contains("uninstall") -> ConfirmationCopy(
                title = "Uninstall App?",
                description = "Slide-X wants to tap $quotedTarget, which may uninstall or deactivate this app."
            )
            reason.contains("deletion") || reason.contains("reset") -> ConfirmationCopy(
                title = "Delete or Reset?",
                description = "Slide-X wants to tap $quotedTarget, which may permanently delete data or reset settings."
            )
            reason.contains("security") || reason.contains("system setting") -> ConfirmationCopy(
                title = "Change Security?",
                description = "Slide-X wants to tap $quotedTarget, which changes security, lock, or account settings."
            )
            reason.contains("permission") -> ConfirmationCopy(
                title = "Grant Permission?",
                description = "Slide-X wants to tap $quotedTarget to allow an app permission."
            )
            reason.contains("phone call") -> ConfirmationCopy(
                title = "Place Phone Call?",
                description = "Slide-X wants to tap $quotedTarget, which may start a phone call."
            )
            reason.contains("install") || reason.contains("download") || reason.contains("export") -> ConfirmationCopy(
                title = "Install or Download?",
                description = "Slide-X wants to tap $quotedTarget to install, download, or export a file."
            )
            reason.contains("submitting typed message") -> {
                val preview = formatDisplayLabel(
                    if (action is AgentAction.TypeText) action.text else decision.label,
                    maxLen = 36,
                    capitalizeFirst = false
                )
                val msgPart = if (preview.isNotEmpty()) "\"$preview\"" else "this message"
                ConfirmationCopy(
                    title = "Send Message?",
                    description = "Slide-X wants to send $msgPart right now."
                )
            }
            reason.contains("sending this message") -> ConfirmationCopy(
                title = "Send Message?",
                description = "Slide-X wants to tap $quotedTarget, which will send this message."
            )
            reason.contains("publishing this post") -> ConfirmationCopy(
                title = "Publish Post?",
                description = "Slide-X wants to tap $quotedTarget, which publishes content publicly."
            )
            else -> ConfirmationCopy(
                title = "Allow Action?",
                description = "Slide-X wants to perform $quotedTarget. Allow only if you trust this action."
            )
        }
    }

    private fun formatDisplayLabel(
        raw: String,
        maxLen: Int = 30,
        capitalizeFirst: Boolean = true
    ): String {
        val singleLine = raw.replace(Regex("\\s+"), " ").trim()
        if (singleLine.isEmpty()) return ""
        val clipped = if (singleLine.length > maxLen) {
            singleLine.take(maxLen - 1).trimEnd() + "…"
        } else {
            singleLine
        }
        return if (capitalizeFirst && clipped[0] in 'a'..'z') {
            clipped[0].uppercaseChar() + clipped.substring(1)
        } else {
            clipped
        }
    }
}
