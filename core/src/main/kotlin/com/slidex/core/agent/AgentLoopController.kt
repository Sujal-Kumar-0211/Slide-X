package com.slidex.core.agent

import com.slidex.core.fastpath.LocalCommandRouter
import com.slidex.core.language.EnglishCommandGate
import com.slidex.core.model.AgentAction
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.AgentMode
import com.slidex.core.model.GuideShape
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.SafetyDecision
import com.slidex.core.model.SafetySettings
import com.slidex.core.model.SafetyTier
import com.slidex.core.model.ScreenSnapshot
import com.slidex.core.providers.AgentLlmClient
import com.slidex.core.providers.ProviderRegistry
import com.slidex.core.safety.SafetyEvaluator
import kotlinx.coroutines.delay

interface ScreenEnvironment {
    suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot?
    suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean
    suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean
    fun emitEvent(event: AgentEvent)
}

/**
 * Silent, low-latency agent loop:
 * 1. English-only gate (silent ignore on any non-English command)
 * 2. Tier-0 payment command guard
 * 3. Instant deterministic local fast-path (10-80ms, zero LLM call)
 * 4. Multi-step LLM loop (compact UI tree first; vision fallback only if tree is sparse)
 */
class AgentLoopController(
    private val llmClient: AgentLlmClient,
    private val environment: ScreenEnvironment
) {

    suspend fun runCommand(
        rawCommand: String,
        providerConfig: ProviderConfig,
        settings: SafetySettings
    ) {
        // 1. Strict English-only gate (silent ignore!)
        val lang = EnglishCommandGate.evaluate(rawCommand)
        if (!lang.allowed) {
            environment.emitEvent(AgentEvent.Ignored(lang.reason))
            environment.emitEvent(AgentEvent.Idle)
            return
        }

        // 2. Hard Tier-0 payment command check
        val cmdSafety = SafetyEvaluator.evaluateCommand(rawCommand)
        if (cmdSafety.tier == SafetyTier.TIER_0_HARD_BLOCK) {
            environment.emitEvent(AgentEvent.Blocked(cmdSafety.reason))
            return
        }

        // 3. Instant local fast-path (no network / no LLM delay!)
        val initialSnap = environment.captureSnapshot(includeScreenshot = false)
        val fastAction = LocalCommandRouter.tryRoute(rawCommand, initialSnap)
        if (fastAction != null) {
            environment.emitEvent(AgentEvent.Running(step = 1, fastPath = true))
            val allowed = checkAndRunAction(fastAction, initialSnap, settings)
            if (!allowed) return
            environment.emitEvent(AgentEvent.Idle)
            return
        }

        // 4. Multi-step LLM loop (strictly silent JSON actions)
        val spec = ProviderRegistry.get(providerConfig.providerId)
        val history = mutableListOf<String>()
        val maxSteps = settings.maxStepsPerCommand.coerceIn(1, 12)

        for (step in 1..maxSteps) {
            environment.emitEvent(AgentEvent.Running(step = step, fastPath = false))

            val treeSnap = environment.captureSnapshot(includeScreenshot = false)
            if (treeSnap == null) {
                environment.emitEvent(AgentEvent.Failed("Accessibility service unavailable."))
                return
            }

            // Use screenshot vision fallback ONLY when UI tree is sparse/canvas and provider supports vision
            val needVision = settings.visionFallbackEnabled && spec.supportsVision && treeSnap.isTreeSparse
            val snapForModel = if (needVision) {
                environment.captureSnapshot(includeScreenshot = true) ?: treeSnap
            } else {
                treeSnap
            }

            val action = try {
                llmClient.nextAction(
                    config = providerConfig,
                    command = rawCommand,
                    snapshot = snapForModel,
                    history = history,
                    includeScreenshot = needVision
                )
            } catch (e: Exception) {
                environment.emitEvent(AgentEvent.Failed(e.message ?: "Provider request failed."))
                return
            }

            when (action) {
                is AgentAction.Done -> {
                    environment.emitEvent(AgentEvent.Idle)
                    return
                }
                is AgentAction.Ignore -> {
                    environment.emitEvent(AgentEvent.Ignored(action.reason))
                    environment.emitEvent(AgentEvent.Idle)
                    return
                }
                is AgentAction.Blocked -> {
                    environment.emitEvent(AgentEvent.Blocked(action.reason))
                    return
                }
                is AgentAction.Wait -> {
                    delay(action.durationMs)
                    history.add("wait")
                }
                else -> {
                    val effectiveAction = coerceForMode(action, settings.agentMode)
                    val summary = summarizeAction(effectiveAction)
                    // Stuck-loop guard: abort cleanly if the exact same action repeats 3 times in a row
                    if (history.size >= 2 && history.last() == summary && history[history.size - 2] == summary) {
                        environment.emitEvent(AgentEvent.Failed("Stopped: repeated action detected."))
                        return
                    }
                    val ok = checkAndRunAction(effectiveAction, snapForModel, settings)
                    if (!ok) return
                    history.add(summary)
                    if (settings.agentMode == AgentMode.GUIDE && effectiveAction is AgentAction.Guide) {
                        environment.emitEvent(AgentEvent.Idle)
                        return
                    }
                    // Small settle pause so the target app finishes transitioning before next tree read
                    delay(if (effectiveAction is AgentAction.OpenApp) 650L else 260L)
                }
            }
        }

        environment.emitEvent(AgentEvent.Idle)
    }

    private suspend fun checkAndRunAction(
        action: AgentAction,
        snapshot: ScreenSnapshot?,
        settings: SafetySettings
    ): Boolean {
        val effective = coerceForMode(action, settings.agentMode)
        val decision = SafetyEvaluator.evaluateAction(effective, snapshot, settings)
        when (decision.tier) {
            SafetyTier.TIER_0_HARD_BLOCK -> {
                environment.emitEvent(AgentEvent.Blocked(decision.reason))
                return false
            }
            SafetyTier.TIER_2_CONFIRM -> {
                environment.emitEvent(AgentEvent.ConfirmNeeded(effective, decision))
                val approved = environment.requestConfirmation(effective, decision)
                if (!approved) {
                    environment.emitEvent(AgentEvent.Idle)
                    return false
                }
            }
            SafetyTier.TIER_1_AUTO -> Unit
        }
        environment.executeAction(effective, settings)
        return true
    }

    /**
     * Skydive Dual-Mode: in GUIDE mode ("Show me how"), turn taps/double-taps/long-presses
     * into non-invasive visual guide highlights so the user learns without accidental clicks.
     */
    private fun coerceForMode(action: AgentAction, mode: AgentMode): AgentAction {
        if (mode != AgentMode.GUIDE) return action
        return when (action) {
            is AgentAction.Tap -> AgentAction.Guide(GuideShape.CIRCLE, action.x, action.y, radiusPx = 58)
            is AgentAction.DoubleTap -> AgentAction.Guide(GuideShape.CIRCLE, action.x, action.y, radiusPx = 64)
            is AgentAction.LongPress -> AgentAction.Guide(GuideShape.RECT, action.x, action.y, widthPx = 180, heightPx = 72)
            is AgentAction.Swipe -> AgentAction.Guide(GuideShape.ARROW, action.startX, action.startY, action.endX, action.endY)
            else -> action
        }
    }

    private fun summarizeAction(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "tap(${action.x},${action.y}:${action.targetLabel.take(16)})"
        is AgentAction.DoubleTap -> "dtap(${action.x},${action.y}:${action.targetLabel.take(16)})"
        is AgentAction.LongPress -> "hold(${action.x},${action.y})"
        is AgentAction.Swipe -> "swipe(${action.startX},${action.startY}->${action.endX},${action.endY})"
        is AgentAction.TypeText -> "type(${action.text.take(16)})"
        is AgentAction.OpenApp -> "open(${action.appQuery})"
        is AgentAction.Global -> "global(${action.type.name})"
        is AgentAction.Guide -> "guide(${action.shape.name}:${action.x},${action.y})"
        else -> "step"
    }
}
