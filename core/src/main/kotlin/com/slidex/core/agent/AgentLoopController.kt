package com.slidex.core.agent

import com.slidex.core.fastpath.LocalCommandRouter
import com.slidex.core.language.CommandAddressSanitizer
import com.slidex.core.language.CommandLanguageGate
import com.slidex.core.model.AgentAction
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.model.SafetyDecision
import com.slidex.core.model.SafetySettings
import com.slidex.core.model.SafetyTier
import com.slidex.core.model.ScreenSnapshot
import com.slidex.core.providers.AgentLlmClient
import com.slidex.core.providers.ProviderRegistry
import com.slidex.core.safety.PaymentBlockPolicy
import com.slidex.core.safety.SafetyEvaluator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

interface ScreenEnvironment {
    suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot?
    suspend fun captureSnapshot(
        includeScreenshot: Boolean,
        existingSnapshot: ScreenSnapshot?
    ): ScreenSnapshot? = captureSnapshot(includeScreenshot)
    suspend fun activePackageName(): String? = captureSnapshot(includeScreenshot = false)?.packageName
    suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean
    suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean
    fun emitEvent(event: AgentEvent)
}

/**
 * Single-mode autonomous, silent, low-latency agent loop:
 * 1. Supported-language gate (English, Hindi, Hinglish allowed; silent ignore otherwise)
 * 2. Tier-0 payment command guard
 * 3. Instant deterministic local fast-path (with automatic LLM fallthrough if direct typing finds no open field)
 * 4. Multi-step LLM loop (compact UI tree first; vision fallback only if tree is sparse)
 */
class AgentLoopController(
    private val llmClient: AgentLlmClient,
    private val environment: ScreenEnvironment
) {

    private enum class ActionOutcome { EXECUTED, FAILED, STOPPED }

    suspend fun runCommand(
        rawCommand: String,
        providerConfig: ProviderConfig,
        settings: SafetySettings,
        precomputedFirstAction: AgentAction? = null,
        precomputedFirstSnapshot: ScreenSnapshot? = null
    ) {
        currentCoroutineContext().ensureActive()
        val addressed = CommandAddressSanitizer.sanitize(rawCommand)
        if (addressed.isNicknameOnly) {
            environment.emitEvent(AgentEvent.Idle)
            return
        }
        val effectiveCommand = addressed.command

        // 1. Supported-language gate: English, Hindi, Hinglish (silent ignore on unsupported languages)
        val lang = CommandLanguageGate.evaluate(effectiveCommand)
        if (!lang.allowed) {
            environment.emitEvent(AgentEvent.Ignored(lang.reason))
            environment.emitEvent(AgentEvent.Idle)
            return
        }

        // 2. Hard Tier-0 payment command check
        val cmdSafety = SafetyEvaluator.evaluateCommand(effectiveCommand)
        if (cmdSafety.tier == SafetyTier.TIER_0_HARD_BLOCK) {
            environment.emitEvent(AgentEvent.Blocked(cmdSafety.reason))
            return
        }

        // 3. Instant local fast-path (no network / no LLM delay!)
        val initialSnap = precomputedFirstSnapshot ?: environment.captureSnapshot(includeScreenshot = false)
        val fastAction = LocalCommandRouter.tryRoute(effectiveCommand, initialSnap)
        if (fastAction != null) {
            if (fastAction is AgentAction.Done) {
                environment.emitEvent(AgentEvent.Idle)
                return
            }
            environment.emitEvent(AgentEvent.Running(step = 1, fastPath = true))
            when (checkAndRunAction(fastAction, initialSnap, settings)) {
                ActionOutcome.EXECUTED -> {
                    environment.emitEvent(AgentEvent.Idle)
                    return
                }
                ActionOutcome.STOPPED -> return
                ActionOutcome.FAILED -> {
                    // If direct typing found no focused box, or an "open X" query actually exists on-screen,
                    // let the multi-step AI locate and interact with it cleanly instead of failing early.
                    val visibleScreenTarget = fastAction is AgentAction.OpenApp &&
                        initialSnap != null &&
                        initialSnap.nodes.any {
                            it.bounds.width > 4 && it.bounds.height > 4 &&
                                it.bestLabel.contains(fastAction.appQuery, ignoreCase = true)
                        }
                    if (fastAction !is AgentAction.TypeText && !visibleScreenTarget) {
                        val msg = if (fastAction is AgentAction.OpenApp) {
                            "App not found: ${fastAction.appQuery}"
                        } else {
                            "Could not execute action on screen."
                        }
                        environment.emitEvent(AgentEvent.Failed(msg))
                        return
                    }
                }
            }
        }

        // 4. Multi-step LLM loop (strictly autonomous JSON actions)
        val spec = ProviderRegistry.get(providerConfig.providerId)
        val history = mutableListOf<String>()
        val maxSteps = settings.maxStepsPerCommand.coerceIn(1, 12)
        var pendingFirstAction = precomputedFirstAction
        var reusableTreeSnap = if (precomputedFirstAction == null) initialSnap else null

        for (step in 1..maxSteps) {
            currentCoroutineContext().ensureActive()
            environment.emitEvent(AgentEvent.Running(step = step, fastPath = false))

            val usePrecomputed = step == 1 && pendingFirstAction != null
            val action: AgentAction
            val snapForModel: ScreenSnapshot

            if (usePrecomputed) {
                val baseSnap = precomputedFirstSnapshot ?: environment.captureSnapshot(includeScreenshot = false)
                if (baseSnap == null) {
                    environment.emitEvent(AgentEvent.Failed("Accessibility service unavailable."))
                    return
                }
                if (PaymentBlockPolicy.isBlockedPackage(baseSnap.packageName)) {
                    environment.emitEvent(AgentEvent.Blocked("Private financial or vault screen detected. Automation paused."))
                    return
                }
                snapForModel = baseSnap
                action = pendingFirstAction!!
                pendingFirstAction = null
            } else {
                val treeSnap = reusableTreeSnap ?: environment.captureSnapshot(includeScreenshot = false)
                reusableTreeSnap = null
                if (treeSnap == null) {
                    environment.emitEvent(AgentEvent.Failed("Accessibility service unavailable."))
                    return
                }

                // Never send UI tree or screenshots of payment, banking, or password/2FA vault apps to any AI model
                if (PaymentBlockPolicy.isBlockedPackage(treeSnap.packageName)) {
                    environment.emitEvent(AgentEvent.Blocked("Private financial or vault screen detected. Automation paused."))
                    return
                }

                // Always attach a live screenshot for vision-capable models when safe (API 30+),
                // because real apps (YouTube, Chrome, games, Compose/Flutter) contain unlabeled icons & visuals
                // even when 4+ text labels exist. Payment/vault/password/OTP screens remain strictly blocked.
                val privacyBlockedShot = settings.blockSensitiveScreenshots && (
                    treeSnap.hasSensitiveInput ||
                        PaymentBlockPolicy.isPaymentScreen(treeSnap.packageName, treeSnap.combinedVisibleText())
                    )
                val needVision = settings.visionFallbackEnabled &&
                    spec.supportsVision &&
                    !privacyBlockedShot
                val rawSnapForModel = if (needVision) {
                    if (!treeSnap.screenshotJpegBase64.isNullOrBlank()) {
                        treeSnap
                    } else {
                        environment.captureSnapshot(includeScreenshot = true, existingSnapshot = treeSnap) ?: treeSnap
                    }
                } else {
                    treeSnap
                }
                if (PaymentBlockPolicy.isBlockedPackage(rawSnapForModel.packageName)) {
                    environment.emitEvent(AgentEvent.Blocked("Private financial or vault screen detected. Automation paused."))
                    return
                }
                val recheckBlockedShot = settings.blockSensitiveScreenshots && (
                    rawSnapForModel.hasSensitiveInput ||
                        PaymentBlockPolicy.isPaymentScreen(rawSnapForModel.packageName, rawSnapForModel.combinedVisibleText())
                    )
                val sendScreenshot = needVision && !recheckBlockedShot && !rawSnapForModel.screenshotJpegBase64.isNullOrBlank()
                snapForModel = if (needVision && !sendScreenshot && rawSnapForModel.screenshotJpegBase64 != null) {
                    rawSnapForModel.copy(screenshotJpegBase64 = null)
                } else {
                    rawSnapForModel
                }

                currentCoroutineContext().ensureActive()
                action = try {
                    llmClient.nextAction(
                        config = providerConfig,
                        command = effectiveCommand,
                        snapshot = snapForModel,
                        history = history,
                        includeScreenshot = sendScreenshot
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    environment.emitEvent(AgentEvent.Failed(e.message ?: "Provider request failed."))
                    return
                }
            }

            currentCoroutineContext().ensureActive()
            when (action) {
                is AgentAction.Done -> {
                    environment.emitEvent(AgentEvent.Idle)
                    return
                }
                is AgentAction.Ignore -> {
                    if (action.reason in MODEL_ERROR_REASONS) {
                        val hint = if (
                            providerConfig.providerId == ProviderId.GOOGLE_GEMINI &&
                            !providerConfig.model.equals("gemini-3.8-flash", ignoreCase = true)
                        ) {
                            "Try gemini-3.8-flash."
                        } else {
                            "Try switching to a faster vision model."
                        }
                        environment.emitEvent(AgentEvent.Failed("AI response error (${action.reason}). $hint"))
                    } else {
                        environment.emitEvent(AgentEvent.Ignored(action.reason))
                        environment.emitEvent(AgentEvent.Idle)
                    }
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
                    val summary = summarizeAction(action)
                    // Stuck-loop guard: abort cleanly on 3x identical repeats OR A->B->A->B ping-pong oscillation
                    val repeatedTriple = history.size >= 2 &&
                        history.last() == summary &&
                        history[history.size - 2] == summary
                    val pingPongLoop = history.size >= 4 &&
                        history[history.size - 2] == summary &&
                        history[history.size - 1] == history[history.size - 3] &&
                        history[history.size - 4] == summary
                    if (repeatedTriple || pingPongLoop) {
                        environment.emitEvent(AgentEvent.Failed("Stopped: repeated action loop detected."))
                        return
                    }
                    val beforeSig = screenSignature(snapForModel)
                    val outcome = checkAndRunAction(action, snapForModel, settings)
                    if (outcome == ActionOutcome.STOPPED) return
                    history.add(if (outcome == ActionOutcome.EXECUTED) summary else "failed:$summary")

                    if (action is AgentAction.OpenApp) {
                        // Wait until the foreground app switches AND renders real UI content (skipping blank splash frames)
                        val prevPkg = snapForModel.packageName
                        var waited = 0L
                        var switched = false
                        while (waited < 950L) {
                            delay(50L)
                            waited += 50L
                            val nextPkg = environment.activePackageName()
                            if (!nextPkg.isNullOrBlank() && nextPkg != prevPkg) {
                                switched = true
                                break
                            }
                        }
                        var settleWaited = 0L
                        val settleCap = if (switched) 560L else 180L
                        while (settleWaited < settleCap) {
                            delay(70L)
                            settleWaited += 70L
                            val launchedSnap = environment.captureSnapshot(includeScreenshot = false)
                            if (launchedSnap != null) {
                                reusableTreeSnap = launchedSnap
                                val readyNodes = launchedSnap.nodes.count {
                                    it.bestLabel.isNotBlank() || it.clickable || it.editable
                                }
                                if (readyNodes >= 3) break
                            }
                        }
                    } else {
                        // Fast adaptive settle: advance right as the live screen updates and reuse fresh tree
                        delay(65L)
                        var waited = 65L
                        while (waited <= 185L) {
                            val nextSnap = environment.captureSnapshot(includeScreenshot = false)
                            if (nextSnap != null && screenSignature(nextSnap) != beforeSig) {
                                reusableTreeSnap = nextSnap
                                break
                            }
                            if (waited >= 185L) break
                            delay(60L)
                            waited += 60L
                        }
                    }
                }
            }
        }

        environment.emitEvent(AgentEvent.Idle)
    }

    private fun screenSignature(snap: ScreenSnapshot): String {
        val topLabels = snap.nodes.asSequence()
            .map { it.bestLabel }
            .filter { it.isNotBlank() }
            .take(5)
            .joinToString("|")
        return "${snap.packageName}#${snap.nodes.size}#$topLabels"
    }

    private suspend fun checkAndRunAction(
        action: AgentAction,
        snapshot: ScreenSnapshot?,
        settings: SafetySettings
    ): ActionOutcome {
        val decision = SafetyEvaluator.evaluateAction(action, snapshot, settings)
        when (decision.tier) {
            SafetyTier.TIER_0_HARD_BLOCK -> {
                environment.emitEvent(AgentEvent.Blocked(decision.reason))
                return ActionOutcome.STOPPED
            }
            SafetyTier.TIER_2_CONFIRM -> {
                val approved = environment.requestConfirmation(action, decision)
                if (!approved) {
                    val reason = decision.reason
                        .replaceFirst(Regex("^Confirm\\s+", RegexOption.IGNORE_CASE), "Blocked by Safety: ")
                    environment.emitEvent(AgentEvent.Blocked(reason))
                    return ActionOutcome.STOPPED
                }
            }
            SafetyTier.TIER_1_AUTO -> Unit
        }
        return if (environment.executeAction(action, settings)) ActionOutcome.EXECUTED else ActionOutcome.FAILED
    }

    private fun summarizeAction(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "tap(${action.x},${action.y}:${action.targetLabel.take(16)})"
        is AgentAction.DoubleTap -> "dtap(${action.x},${action.y}:${action.targetLabel.take(16)})"
        is AgentAction.LongPress -> "hold(${action.x},${action.y})"
        is AgentAction.Swipe -> "swipe(${action.startX},${action.startY}->${action.endX},${action.endY})"
        is AgentAction.TypeText -> "type(${action.text.take(16)})"
        is AgentAction.OpenApp -> "open(${action.appQuery})"
        is AgentAction.Global -> "global(${action.type.name})"
        else -> "step"
    }

    private companion object {
        val MODEL_ERROR_REASONS = setOf(
            "invalid_model_output",
            "invalid_json",
            "unknown_action",
            "empty_app",
            "unknown_global"
        )
    }
}
