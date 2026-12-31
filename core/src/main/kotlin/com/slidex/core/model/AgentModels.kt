package com.slidex.core.model

data class RectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

data class ScreenNode(
    val id: Int,
    val text: String,
    val contentDesc: String,
    val viewId: String,
    val className: String,
    val packageName: String,
    val bounds: RectBounds,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val isSensitive: Boolean = false,
    val hint: String = ""
) {
    val bestLabel: String
        get() = when {
            text.isNotBlank() -> text.trim()
            contentDesc.isNotBlank() -> contentDesc.trim()
            hint.isNotBlank() -> hint.trim()
            else -> ""
        }
}

data class ScreenSnapshot(
    val packageName: String,
    val activityName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val nodes: List<ScreenNode>,
    val screenshotJpegBase64: String? = null,
    val isTreeSparse: Boolean = false,
    val hasSensitiveInput: Boolean = false
) {
    fun combinedVisibleText(): String = buildString {
        nodes.forEach { n ->
            if (n.text.isNotBlank()) append(n.text).append(' ')
            if (n.contentDesc.isNotBlank()) append(n.contentDesc).append(' ')
        }
    }
}

enum class GlobalActionType {
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS,
    QUICK_SETTINGS
}

sealed class AgentAction {
    data class Tap(
        val x: Int,
        val y: Int,
        val targetLabel: String = "",
        val packageName: String = ""
    ) : AgentAction()

    data class DoubleTap(
        val x: Int,
        val y: Int,
        val targetLabel: String = "",
        val packageName: String = ""
    ) : AgentAction()

    data class LongPress(
        val x: Int,
        val y: Int,
        val targetLabel: String = "",
        val packageName: String = ""
    ) : AgentAction()

    data class Swipe(
        val startX: Int,
        val startY: Int,
        val endX: Int,
        val endY: Int,
        val durationMs: Long = 260L
    ) : AgentAction()

    data class TypeText(
        val text: String,
        val x: Int? = null,
        val y: Int? = null,
        val clearFirst: Boolean = false,
        val submitAfter: Boolean = false,
        val targetLabel: String = ""
    ) : AgentAction()

    data class Global(val type: GlobalActionType) : AgentAction()

    data class OpenApp(val appQuery: String) : AgentAction()

    data class Wait(val durationMs: Long = 350L) : AgentAction()

    data class Done(val summary: String = "") : AgentAction()

    data class Ignore(val reason: String = "unsupported_language") : AgentAction()

    data class Blocked(val reason: String) : AgentAction()
}

enum class SafetyTier {
    TIER_0_HARD_BLOCK,
    TIER_1_AUTO,
    TIER_2_CONFIRM
}

data class SafetyDecision(
    val tier: SafetyTier,
    val reason: String,
    val label: String = ""
)

data class SafetySettings(
    val protectSensitiveFields: Boolean = true,
    val blockSensitiveScreenshots: Boolean = true,
    val confirmSensitiveAuth: Boolean = true,
    val confirmUninstall: Boolean = true,
    val confirmDelete: Boolean = true,
    val confirmSecurityChanges: Boolean = true,
    val confirmPermissions: Boolean = true,
    val confirmCalls: Boolean = true,
    val confirmDownloadsAndInstalls: Boolean = true,
    val confirmSendMessage: Boolean = true,
    val confirmPublicPost: Boolean = true,
    val typingRingEnabled: Boolean = true,
    val visionFallbackEnabled: Boolean = true,
    val maxStepsPerCommand: Int = 8,
    val handsFreeVoiceEnabled: Boolean = true,
    val allowVoiceBargeIn: Boolean = false,
    val maxCommandDurationMs: Long = 45_000L
)

enum class AgentCycleState {
    IDLE,
    LISTENING,
    PROCESSING,
    EXECUTING,
    COOLDOWN
}

data class AudioCommandResult(
    val transcript: String,
    val action: AgentAction? = null
)

sealed class AgentEvent {
    object Idle : AgentEvent()
    object Listening : AgentEvent()
    data class Running(val step: Int, val fastPath: Boolean) : AgentEvent()
    data class Blocked(val reason: String) : AgentEvent()
    data class Ignored(val reason: String) : AgentEvent()
    data class Failed(val error: String) : AgentEvent()
    data class ConfirmNeeded(val action: AgentAction, val decision: SafetyDecision) : AgentEvent()
}
