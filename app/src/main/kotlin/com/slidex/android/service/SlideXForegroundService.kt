package com.slidex.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.slidex.android.MainActivity
import com.slidex.android.R
import com.slidex.android.SlideXApp
import com.slidex.android.engine.AndroidActionExecutor
import com.slidex.android.overlay.FloatingOverlayController
import com.slidex.android.overlay.HudState
import com.slidex.android.ui.PermissionUtils
import com.slidex.core.agent.AgentCycleCoordinator
import com.slidex.core.agent.AgentLoopController
import com.slidex.core.agent.ScreenEnvironment
import com.slidex.core.fastpath.LocalCommandRouter
import com.slidex.core.language.CommandAddressSanitizer
import com.slidex.core.language.CommandLanguageGate
import com.slidex.core.model.AgentAction
import com.slidex.core.model.AgentCycleState
import com.slidex.core.model.AgentEvent
import com.slidex.core.model.SafetyDecision
import com.slidex.core.model.SafetySettings
import com.slidex.core.model.SafetyTier
import com.slidex.core.model.ScreenSnapshot
import com.slidex.core.providers.ProviderRegistry
import com.slidex.core.safety.ConfirmationPromptFormatter
import com.slidex.core.safety.PaymentBlockPolicy
import com.slidex.core.safety.SafetyEvaluator
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground Service keeping the always-on pointer cursor, deterministic command cycle,
 * and silent AudioRecord-based English/Hindi/Hinglish voice listener alive.
 *
 * Cycle: IDLE -> LISTENING -> PROCESSING -> EXECUTING -> COOLDOWN -> LISTENING
 * - Zero Google SpeechRecognizer beep loops (Gemini/OpenAI/Groq use native silent WAV audio).
 * - Google Gemini uses single-hop voice + live screenshot + UI tree for Skydive-style responsiveness.
 * - Single-owner [AgentCycleCoordinator] prevents hangs, overlapping taps, and duplicate command thrashing.
 */
class SlideXForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stoppedUnconfigured = false
    @Volatile
    private var voiceMuted = false

    private lateinit var cycle: AgentCycleCoordinator
    private lateinit var overlay: FloatingOverlayController
    private lateinit var executor: AndroidActionExecutor
    private lateinit var voice: VoiceCommandController
    private lateinit var loopController: AgentLoopController

    override fun onCreate() {
        super.onCreate()
        val app = application as SlideXApp
        val settings = app.container.settings
        val appsIndex = app.container.appsIndex
        val llmClient = app.container.llmClient

        overlay = FloatingOverlayController(context = this)

        cycle = AgentCycleCoordinator(
            scope = scope,
            duplicateWindowMs = 220L,
            minInterruptGuardMs = 200L,
            cooldownMs = 120L,
            onCancelActive = {
                overlay.setWorkingHudState(false)
                overlay.showIdleCursor()
            },
            onEnterCooldown = { _ ->
                overlay.setWorkingHudState(false)
                // Keep cursor right where it last moved — never snap back
                overlay.showIdleCursor()
            },
            onResumeListening = { gen ->
                if (!stoppedUnconfigured &&
                    !voiceMuted &&
                    cycle.isCurrent(gen) &&
                    !cycle.isBusy() &&
                    cycle.state.value != AgentCycleState.COOLDOWN &&
                    PermissionUtils.hasMicrophone(this) &&
                    settings.safetySettings.value.handsFreeVoiceEnabled
                ) {
                    voice.resumeIfAlive()
                }
            },
            onTimeout = { gen ->
                if (cycle.isCurrent(gen)) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Failed("Timed out — returned to Ready.")
                }
            },
            onFailure = { gen, error ->
                if (cycle.isCurrent(gen)) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Failed(error.message ?: "Action failed.")
                }
            }
        )

        voice = VoiceCommandController(
            context = this,
            voskEngine = app.container.voskEngine,
            useSilentNativeAudio = {
                val pid = settings.activeProviderId.value
                llmClient.supportsSilentAudio(pid, settings.getModelFast(pid))
            },
            isNativeSingleHopAudio = {
                val pid = settings.activeProviderId.value
                llmClient.supportsSingleHopAudioAction(pid, settings.getModelFast(pid))
            },
            canInstantFastRoute = { spoken ->
                val pid = settings.activeProviderId.value
                val model = settings.getModelFast(pid)
                val useNativeAudio = llmClient.supportsSingleHopAudioAction(pid, model) ||
                    llmClient.supportsSilentAudio(pid, model)
                isInstantControlOrFastCommand(
                    rawCommand = spoken,
                    protectSensitive = settings.safetySettings.value.protectSensitiveFields,
                    useNativeAudio = useNativeAudio
                )
            },
            isWorkBusy = {
                cycle.isBusy() || cycle.state.value == AgentCycleState.COOLDOWN
            },
            onResult = { spoken ->
                if (!stoppedUnconfigured && spoken.isNotBlank()) {
                    runCommand(spoken)
                }
            },
            onAudioUtterance = { wavBytes ->
                if (!stoppedUnconfigured && wavBytes.isNotEmpty()) {
                    handleAudioUtterance(wavBytes)
                }
            },
            onListeningHudChange = { active ->
                if (!stoppedUnconfigured && !cycle.isBusy() && cycle.state.value != AgentCycleState.COOLDOWN) {
                    overlay.setHudState(if (active) HudState.LISTENING else HudState.READY)
                }
            },
            onSpeechLevel = { level ->
                if (!stoppedUnconfigured && !cycle.isBusy() && cycle.state.value != AgentCycleState.COOLDOWN) {
                    overlay.updateListeningLevel(level)
                }
            },
            onStateChange = { listening ->
                if (!cycle.isBusy() && cycle.state.value != AgentCycleState.COOLDOWN) {
                    val cur = _agentEvent.value
                    if (listening) {
                        cycle.markListening()
                        if (cur !is AgentEvent.Blocked && cur !is AgentEvent.Failed) {
                            _agentEvent.value = AgentEvent.Listening
                        }
                    } else if (cur is AgentEvent.Listening) {
                        _agentEvent.value = AgentEvent.Idle
                    }
                }
            },
            onFatalError = { message ->
                if (!cycle.isBusy()) {
                    _agentEvent.value = AgentEvent.Failed(message)
                }
            }
        )

        overlay.setOnStopWorkingListener {
            stopCurrentTaskAndWait()
        }

        executor = AndroidActionExecutor(packageName, appsIndex, overlay)

        loopController = AgentLoopController(
            llmClient = llmClient,
            environment = object : ScreenEnvironment {
                override suspend fun captureSnapshot(includeScreenshot: Boolean): ScreenSnapshot? {
                    return captureSafeSnapshot(includeScreenshot, settings.safetySettings.value)
                }

                override suspend fun captureSnapshot(
                    includeScreenshot: Boolean,
                    existingSnapshot: ScreenSnapshot?
                ): ScreenSnapshot? {
                    return captureSafeSnapshot(includeScreenshot, settings.safetySettings.value, existingSnap = existingSnapshot)
                }

                override suspend fun activePackageName(): String? {
                    return SlideXAccessibilityService.instance?.getActivePackageName(packageName)
                }

                override suspend fun executeAction(action: AgentAction, settings: SafetySettings): Boolean {
                    return executor.execute(action, settings)
                }

                override suspend fun requestConfirmation(action: AgentAction, decision: SafetyDecision): Boolean {
                    val gen = cycle.currentGeneration()
                    return cycle.withTimeoutPaused(gen) {
                        _agentEvent.value = AgentEvent.ConfirmNeeded(action, decision)
                        val copy = ConfirmationPromptFormatter.format(action, decision)
                        val approved = overlay.awaitSafetyConfirmation(copy.title, copy.description)
                        if (approved) {
                            // Let the compositor remove the popup cleanly before the cursor/AI moves.
                            delay(70L)
                            if (cycle.isCurrent(gen) && cycle.isBusy()) {
                                _agentEvent.value = AgentEvent.Running(step = 1, fastPath = false)
                            }
                        }
                        approved
                    }
                }

                override fun emitEvent(event: AgentEvent) {
                    if ((event is AgentEvent.Running || event is AgentEvent.ConfirmNeeded) && !cycle.isBusy()) {
                        return
                    }
                    _agentEvent.value = event
                    when (event) {
                        is AgentEvent.Listening -> overlay.setHudState(HudState.LISTENING)
                        is AgentEvent.Running -> overlay.setHudState(HudState.WORKING)
                        is AgentEvent.ConfirmNeeded -> Unit // Keep HUD frozen in Working behind the popup
                        is AgentEvent.Blocked,
                        is AgentEvent.Failed,
                        is AgentEvent.Idle,
                        is AgentEvent.Ignored -> overlay.setHudState(HudState.READY)
                    }
                }
            }
        )

        createNotificationChannel()
        startForegroundSafely()
        if (!settings.hasKeyOrLocalConfigured(settings.activeProviderId.value)) {
            val msg = "Configure an AI provider first."
            stoppedUnconfigured = true
            _agentEvent.value = AgentEvent.Failed(msg)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            settings.setServiceRunning(false)
            stopSelf()
            return
        }
        overlay.attachAndShowCursor()
        overlay.showWorkingHud(isWorking = false)
        settings.setServiceRunning(true)
        instance = this
        scope.launch(Dispatchers.IO) {
            val baseUrl = settings.getActiveProviderConfig().baseUrl
            if (baseUrl.isNotBlank()) {
                app.container.httpTransport.prewarmHost(baseUrl)
            }
        }
        if (PermissionUtils.hasMicrophone(this)) {
            if (!voiceMuted && settings.safetySettings.value.handsFreeVoiceEnabled) {
                voice.startContinuous(resolveEnglishLocale())
            }
        } else {
            _agentEvent.value = AgentEvent.Failed("Allow Microphone permission for voice commands.")
        }

        // Apply live changes to active provider or hands-free setting immediately without service restart.
        scope.launch {
            combine(
                settings.activeProviderId,
                settings.safetySettings.map { it.handsFreeVoiceEnabled }
            ) { pid, handsFree -> pid to handsFree }
                .distinctUntilChanged()
                .drop(1)
                .collect { (pid, handsFree) ->
                    if (stoppedUnconfigured) return@collect
                    launch(Dispatchers.IO) {
                        val baseUrl = settings.getProviderConfig(pid).baseUrl
                        if (baseUrl.isNotBlank()) {
                            app.container.httpTransport.prewarmHost(baseUrl)
                        }
                    }
                    if (!handsFree || voiceMuted) {
                        voice.stop()
                        if (!cycle.isBusy() && _agentEvent.value is AgentEvent.Listening) {
                            _agentEvent.value = AgentEvent.Idle
                        }
                    } else if (!cycle.isBusy() &&
                        cycle.state.value != AgentCycleState.COOLDOWN &&
                        PermissionUtils.hasMicrophone(this@SlideXForegroundService)
                    ) {
                        if (settings.hasKeyOrLocalConfigured(settings.activeProviderId.value)) {
                            voice.startContinuous(resolveEnglishLocale())
                            voice.refreshMode(resolveEnglishLocale())
                        }
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (stoppedUnconfigured) {
            stopSelf()
            return START_NOT_STICKY
        }
        val app = application as SlideXApp
        val settings = app.container.settings
        when (intent?.action) {
            ACTION_STOP -> {
                stopAllAndExit()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                toggleVoiceMute()
                return START_STICKY
            }
            ACTION_RUN_TEXT -> {
                if (!settings.hasKeyOrLocalConfigured(settings.activeProviderId.value)) {
                    val msg = "Configure an AI provider first."
                    _agentEvent.value = AgentEvent.Failed(msg)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    stoppedUnconfigured = true
                    stopSelf()
                    return START_NOT_STICKY
                }
                val cmd = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
                if (cmd.isNotBlank()) runCommand(cmd)
            }
            else -> {
                if (!settings.hasKeyOrLocalConfigured(settings.activeProviderId.value)) {
                    val msg = "Configure an AI provider first."
                    _agentEvent.value = AgentEvent.Failed(msg)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    stoppedUnconfigured = true
                    stopSelf()
                    return START_NOT_STICKY
                }
                overlay.attachAndShowCursor()
                val workingNow = cycle.isBusy()
                overlay.showWorkingHud(isWorking = workingNow)
                if (!workingNow &&
                    cycle.state.value != AgentCycleState.COOLDOWN &&
                    !voiceMuted &&
                    PermissionUtils.hasMicrophone(this) &&
                    settings.safetySettings.value.handsFreeVoiceEnabled
                ) {
                    voice.startContinuous(resolveEnglishLocale())
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        voiceMuted = false
        cycle.stopAll()
        voice.destroy()
        overlay.detachAll()
        (application as SlideXApp).container.settings.setServiceRunning(false)
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }

    fun onAccessibilityConnected() {
        if (!stoppedUnconfigured) {
            overlay.ensureOverlaysPermanent()
        }
    }

    fun ensureOverlaysVisibleIfNeeded() {
        if (!stoppedUnconfigured && overlay.needsPermanentEnsure()) {
            overlay.ensureOverlaysPermanent()
        }
    }

    fun onAccessibilityDetached() {
        if (!stoppedUnconfigured) {
            overlay.migrateBeforeAccessibilityDetach()
        }
    }

    private suspend fun captureSafeSnapshot(
        includeScreenshot: Boolean,
        safety: SafetySettings,
        existingSnap: ScreenSnapshot? = null
    ): ScreenSnapshot? {
        val a11y = SlideXAccessibilityService.instance ?: return null
        val base = existingSnap ?: a11y.captureUiSnapshot(packageName, safety.protectSensitiveFields) ?: return null
        if (!includeScreenshot) return base
        val blockedShot = safety.blockSensitiveScreenshots && (
            base.hasSensitiveInput ||
                PaymentBlockPolicy.isBlockedPackage(base.packageName) ||
                PaymentBlockPolicy.isPaymentScreen(base.packageName, base.combinedVisibleText())
            )
        if (blockedShot) return base

        val jpg = a11y.captureScreenshotBase64()
        val livePkg = a11y.getActivePackageName(packageName)
        val refreshed = if (livePkg.isNotBlank() && livePkg != base.packageName) {
            a11y.captureUiSnapshot(packageName, safety.protectSensitiveFields) ?: base
        } else {
            base
        }
        val refreshedBlocked = safety.blockSensitiveScreenshots && (
            refreshed.hasSensitiveInput ||
                PaymentBlockPolicy.isBlockedPackage(refreshed.packageName) ||
                PaymentBlockPolicy.isPaymentScreen(refreshed.packageName, refreshed.combinedVisibleText())
            )
        return if (refreshedBlocked || jpg.isNullOrBlank()) refreshed else refreshed.copy(screenshotJpegBase64 = jpg)
    }

    private fun isInstantControlOrFastCommand(
        rawCommand: String,
        protectSensitive: Boolean,
        useNativeAudio: Boolean
    ): Boolean {
        val rawNorm = normalizeControlCommand(rawCommand)
        if (rawNorm in STOP_SERVICE_KEYWORDS || rawNorm in CANCEL_TASK_KEYWORDS) return true
        val addressed = CommandAddressSanitizer.sanitize(rawCommand)
        if (addressed.isNicknameOnly) return false
        val effectiveCommand = addressed.command
        val norm = normalizeControlCommand(effectiveCommand)
        if (norm in STOP_SERVICE_KEYWORDS || norm in CANCEL_TASK_KEYWORDS) return true
        if (SafetyEvaluator.evaluateCommand(effectiveCommand).tier == SafetyTier.TIER_0_HARD_BLOCK) return true

        val a11y = SlideXAccessibilityService.instance
        val (w, h) = a11y?.getScreenDimensions() ?: (0 to 0)
        val fast = LocalCommandRouter.tryRouteFastNoTree(effectiveCommand, w, h)
        if (useNativeAudio) {
            // On native-audio providers, only fast-route unambiguous zero-network actions (Global/Swipe/Done)
            // or verified installed apps — never let US-English Vosk hijack typing or misheard Indian app names!
            return when (fast) {
                is AgentAction.Global, is AgentAction.Swipe, is AgentAction.Done -> true
                is AgentAction.OpenApp -> (application as SlideXApp).container.appsIndex.findPackage(fast.appQuery) != null
                else -> false
            }
        }
        if (fast != null) return true
        val snap = a11y?.captureUiSnapshot(packageName, protectSensitive) ?: return false
        return LocalCommandRouter.tryRoute(effectiveCommand, snap) != null
    }

    private fun handleAudioUtterance(wavBytes: ByteArray) {
        if (cycle.isBusy() || cycle.state.value == AgentCycleState.COOLDOWN) {
            voice.pauseForAction()
            return
        }

        val app = application as SlideXApp
        val settings = app.container.settings
        val llmClient = app.container.llmClient
        val config = settings.getActiveProviderConfig()
        val safety = settings.safetySettings.value

        // Strict single-task lock: shut mic OFF synchronously before starting AI work.
        voice.pauseForAction()

        val decision = cycle.submitCommand(
            rawCommand = "",
            commandTimeoutMs = safety.maxCommandDurationMs,
            allowReplace = false,
            isAudioSubmission = true
        ) { gen ->
            overlay.showWorkingHud(isWorking = true)
            _agentEvent.value = AgentEvent.Running(step = 1, fastPath = false)

            val spec = ProviderRegistry.get(config.providerId)
            if (llmClient.supportsSingleHopAudioAction(config.providerId, config.model)) {
                val treeSnap = captureSafeSnapshot(includeScreenshot = false, safety = safety)
                val safeForScreen = treeSnap != null &&
                    !PaymentBlockPolicy.isBlockedPackage(treeSnap.packageName)
                val canAttachShot = safeForScreen &&
                    safety.visionFallbackEnabled &&
                    spec.supportsVision &&
                    !(safety.blockSensitiveScreenshots && (
                        treeSnap!!.hasSensitiveInput ||
                            PaymentBlockPolicy.isPaymentScreen(treeSnap.packageName, treeSnap.combinedVisibleText())
                        ))
                val snapForAudio = when {
                    !safeForScreen -> null
                    canAttachShot -> captureSafeSnapshot(includeScreenshot = true, safety = safety, existingSnap = treeSnap) ?: treeSnap
                    else -> treeSnap
                }
                val finalSnap = snapForAudio?.let { s ->
                    val recheckBlocked = PaymentBlockPolicy.isBlockedPackage(s.packageName) ||
                        (safety.blockSensitiveScreenshots && (
                            s.hasSensitiveInput ||
                                PaymentBlockPolicy.isPaymentScreen(s.packageName, s.combinedVisibleText())
                            ))
                    if (recheckBlocked) s.copy(screenshotJpegBase64 = null) else s
                }
                val sendShot = finalSnap != null && canAttachShot && !finalSnap.screenshotJpegBase64.isNullOrBlank() &&
                    !PaymentBlockPolicy.isBlockedPackage(finalSnap.packageName)

                var cloudAudioErr: Throwable? = null
                val audioResult = try {
                    if (finalSnap != null && !PaymentBlockPolicy.isBlockedPackage(finalSnap.packageName)) {
                        llmClient.nextActionFromAudio(config, wavBytes, finalSnap, includeScreenshot = sendShot)
                    } else {
                        // On blocked/unavailable screens, only transcribe audio (never send screen pixels/nodes).
                        val t = llmClient.transcribeAudio(config, wavBytes)?.trim().orEmpty()
                        if (t.isEmpty()) null else com.slidex.core.model.AudioCommandResult(t, null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    cloudAudioErr = t
                    null
                }

                if (!cycle.isCurrent(gen)) return@submitCommand
                var transcript = audioResult?.transcript?.trim().orEmpty()
                var firstAction = audioResult?.action
                // Only fall back to offline Vosk if the cloud audio call failed or returned null (never on intentional empty_speech).
                if (transcript.isEmpty() && (cloudAudioErr != null || audioResult == null)) {
                    val voskFallback = withContext(Dispatchers.IO) {
                        val pcm = if (wavBytes.size > 44) wavBytes.copyOfRange(44, wavBytes.size) else ByteArray(0)
                        app.container.voskEngine.transcribePcm16(pcm)?.trim().orEmpty()
                    }
                    if (!cycle.isCurrent(gen)) return@submitCommand
                    if (voskFallback.isNotEmpty() && CommandLanguageGate.evaluate(voskFallback).allowed) {
                        transcript = voskFallback
                        firstAction = null
                    } else if (cloudAudioErr != null) {
                        throw cloudAudioErr
                    }
                }
                if (transcript.isEmpty()) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Idle
                    return@submitCommand
                }
                if (handleControlKeywords(transcript)) return@submitCommand
                if (firstAction is AgentAction.Ignore &&
                    (firstAction.reason == "empty_speech" || firstAction.reason == "nickname_only")
                ) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Idle
                    return@submitCommand
                }
                val addressed = CommandAddressSanitizer.sanitize(transcript)
                if (addressed.isNicknameOnly) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Idle
                    return@submitCommand
                }
                val effectiveTranscript = addressed.command
                if (addressed.hadNicknamePrefix && handleControlKeywords(effectiveTranscript)) return@submitCommand
                if (!cycle.checkAndRecordTranscript(effectiveTranscript)) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Idle
                    return@submitCommand
                }
                // Enforce local language (EN/HI/Hinglish) + Tier-0 safety BEFORE executing any single-hop action!
                val lang = CommandLanguageGate.evaluate(effectiveTranscript)
                if (!lang.allowed) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Ignored(lang.reason)
                    _agentEvent.value = AgentEvent.Idle
                    return@submitCommand
                }
                val cmdSafety = SafetyEvaluator.evaluateCommand(effectiveTranscript)
                if (cmdSafety.tier == SafetyTier.TIER_0_HARD_BLOCK) {
                    overlay.setWorkingHudState(false)
                    _agentEvent.value = AgentEvent.Blocked(cmdSafety.reason)
                    return@submitCommand
                }
                cycle.markExecuting(gen)
                loopController.runCommand(
                    rawCommand = effectiveTranscript,
                    providerConfig = config,
                    settings = safety,
                    precomputedFirstAction = firstAction,
                    precomputedFirstSnapshot = if (firstAction != null) finalSnap else null
                )
            } else {
                // Capture UI tree + live screenshot concurrently while OpenAI/Groq transcribes audio in the cloud.
                coroutineScope {
                    val snapJob = async(Dispatchers.Default) {
                        val treeSnap = captureSafeSnapshot(includeScreenshot = false, safety = safety) ?: return@async null
                        if (PaymentBlockPolicy.isBlockedPackage(treeSnap.packageName)) return@async treeSnap
                        val canShot = safety.visionFallbackEnabled &&
                            spec.supportsVision &&
                            !(safety.blockSensitiveScreenshots && (
                                treeSnap.hasSensitiveInput ||
                                    PaymentBlockPolicy.isPaymentScreen(treeSnap.packageName, treeSnap.combinedVisibleText())
                                ))
                        if (canShot) {
                            captureSafeSnapshot(includeScreenshot = true, safety = safety, existingSnap = treeSnap) ?: treeSnap
                        } else {
                            treeSnap
                        }
                    }

                    var cloudErr: Throwable? = null
                    var transcript = try {
                        llmClient.transcribeAudio(config, wavBytes)?.trim().orEmpty()
                    } catch (e: CancellationException) {
                        snapJob.cancel()
                        throw e
                    } catch (t: Throwable) {
                        cloudErr = t
                        ""
                    }
                    if (!cycle.isCurrent(gen)) {
                        snapJob.cancel()
                        return@coroutineScope
                    }
                    if (transcript.isEmpty() && cloudErr != null) {
                        val voskFallback = withContext(Dispatchers.IO) {
                            val pcm = if (wavBytes.size > 44) wavBytes.copyOfRange(44, wavBytes.size) else ByteArray(0)
                            app.container.voskEngine.transcribePcm16(pcm)?.trim().orEmpty()
                        }
                        if (!cycle.isCurrent(gen)) {
                            snapJob.cancel()
                            return@coroutineScope
                        }
                        if (voskFallback.isNotEmpty() && CommandLanguageGate.evaluate(voskFallback).allowed) {
                            transcript = voskFallback
                        } else {
                            snapJob.cancel()
                            throw cloudErr
                        }
                    }
                    if (transcript.isEmpty()) {
                        snapJob.cancel()
                        overlay.setWorkingHudState(false)
                        _agentEvent.value = AgentEvent.Idle
                        return@coroutineScope
                    }
                    if (handleControlKeywords(transcript)) {
                        snapJob.cancel()
                        return@coroutineScope
                    }
                    val addressed = CommandAddressSanitizer.sanitize(transcript)
                    if (addressed.isNicknameOnly) {
                        snapJob.cancel()
                        overlay.setWorkingHudState(false)
                        _agentEvent.value = AgentEvent.Idle
                        return@coroutineScope
                    }
                    val effectiveTranscript = addressed.command
                    if (addressed.hadNicknamePrefix && handleControlKeywords(effectiveTranscript)) {
                        snapJob.cancel()
                        return@coroutineScope
                    }
                    if (!cycle.checkAndRecordTranscript(effectiveTranscript)) {
                        snapJob.cancel()
                        overlay.setWorkingHudState(false)
                        _agentEvent.value = AgentEvent.Idle
                        return@coroutineScope
                    }
                    val prefetchedSnap = snapJob.await()
                    if (!cycle.isCurrent(gen)) return@coroutineScope
                    cycle.markExecuting(gen)
                    loopController.runCommand(
                        rawCommand = effectiveTranscript,
                        providerConfig = config,
                        settings = safety,
                        precomputedFirstSnapshot = prefetchedSnap
                    )
                }
            }
        }
        if (decision == AgentCycleCoordinator.SubmitDecision.IGNORED_BUSY_TOO_SOON ||
            decision == AgentCycleCoordinator.SubmitDecision.IGNORED_DUPLICATE
        ) {
            val shouldResume = !voiceMuted &&
                !cycle.isBusy() &&
                cycle.state.value != AgentCycleState.COOLDOWN &&
                PermissionUtils.hasMicrophone(this) &&
                safety.handsFreeVoiceEnabled
            if (shouldResume) {
                voice.resumeIfAlive()
            }
        }
    }

    private fun normalizeControlCommand(rawCommand: String): String =
        rawCommand
            .trim()
            .lowercase()
            .replace(Regex("[.!?,।॥]+$"), "")
            .replace(Regex("\\s+"), " ")

    private fun handleControlKeywords(rawCommand: String): Boolean {
        val lowerCmd = normalizeControlCommand(rawCommand)
        if (lowerCmd in STOP_SERVICE_KEYWORDS) {
            stopAllAndExit()
            return true
        }
        if (lowerCmd in CANCEL_TASK_KEYWORDS) {
            stopCurrentTaskAndWait()
            return true
        }
        return false
    }

    private fun runCommand(rawCommand: String) {
        if (handleControlKeywords(rawCommand)) return
        if (cycle.isBusy() || cycle.state.value == AgentCycleState.COOLDOWN) {
            voice.pauseForAction()
            return
        }

        val app = application as SlideXApp
        val settings = app.container.settings
        val config = settings.getActiveProviderConfig()
        val safety = settings.safetySettings.value
        val addressed = CommandAddressSanitizer.sanitize(rawCommand)
        if (addressed.isNicknameOnly) {
            if (!voiceMuted && PermissionUtils.hasMicrophone(this) && safety.handsFreeVoiceEnabled) {
                voice.resumeIfAlive()
            }
            return
        }
        val effectiveCommand = addressed.command
        if (addressed.hadNicknamePrefix && handleControlKeywords(effectiveCommand)) return
        val lang = CommandLanguageGate.evaluate(effectiveCommand)
        if (!lang.allowed) {
            // Do not flicker Working/Ready on unsupported-language or filler transcripts; resume listening cleanly.
            if (!voiceMuted && PermissionUtils.hasMicrophone(this) && safety.handsFreeVoiceEnabled) {
                voice.resumeIfAlive()
            }
            return
        }

        voice.pauseForAction()
        val decision = cycle.submitCommand(
            rawCommand = effectiveCommand,
            commandTimeoutMs = safety.maxCommandDurationMs,
            allowReplace = false
        ) { gen ->
            overlay.showWorkingHud(isWorking = true)
            cycle.markExecuting(gen)
            loopController.runCommand(effectiveCommand, config, safety)
        }
        if (decision == AgentCycleCoordinator.SubmitDecision.IGNORED_DUPLICATE ||
            decision == AgentCycleCoordinator.SubmitDecision.IGNORED_BUSY_TOO_SOON
        ) {
            if (!voiceMuted &&
                !cycle.isBusy() &&
                cycle.state.value != AgentCycleState.COOLDOWN &&
                PermissionUtils.hasMicrophone(this) &&
                safety.handsFreeVoiceEnabled
            ) {
                voice.resumeIfAlive()
            }
        }
    }

    private fun stopCurrentTaskAndWait() {
        voice.pauseForAction()
        val resumeVoice = !voiceMuted &&
            (application as SlideXApp).container.settings.safetySettings.value.handsFreeVoiceEnabled
        cycle.cancelCurrentAndCooldown(resumeListening = resumeVoice)
        overlay.showWorkingHud(isWorking = false)
        overlay.showIdleCursor()
        _agentEvent.value = AgentEvent.Idle
    }

    private fun toggleVoiceMute() {
        voiceMuted = !voiceMuted
        val settings = (application as SlideXApp).container.settings
        if (voiceMuted) {
            voice.stop()
            if (!cycle.isBusy() && _agentEvent.value is AgentEvent.Listening) {
                _agentEvent.value = AgentEvent.Idle
            }
        } else {
            if (!cycle.isBusy() &&
                cycle.state.value != AgentCycleState.COOLDOWN &&
                PermissionUtils.hasMicrophone(this) &&
                settings.safetySettings.value.handsFreeVoiceEnabled &&
                settings.hasKeyOrLocalConfigured(settings.activeProviderId.value)
            ) {
                voice.startContinuous(resolveEnglishLocale())
            }
        }
        updateNotification()
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(PermissionUtils.hasMicrophone(this)))
    }

    private fun stopAllAndExit() {
        cycle.stopAll()
        voice.stop()
        overlay.detachAll()
        _agentEvent.value = AgentEvent.Idle
        (application as SlideXApp).container.settings.setServiceRunning(false)
        stopSelf()
    }

    private fun resolveEnglishLocale(): String {
        val current = Locale.getDefault()
        return if (current.language.equals("en", ignoreCase = true) && current.country.isNotBlank()) {
            current.toLanguageTag()
        } else {
            "en-US"
        }
    }

    private fun startForegroundSafely() {
        val hasMic = PermissionUtils.hasMicrophone(this)
        val notification = buildNotification(hasMic)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            try {
                startForeground(NOTIFICATION_ID, notification, type)
            } catch (_: SecurityException) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMic) {
            try {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } catch (_: SecurityException) {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(hasMic: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SlideXForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleMuteIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SlideXForegroundService::class.java).apply { action = ACTION_TOGGLE_MUTE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val bodyText = when {
            !hasMic -> "Allow Microphone permission so Slide-X AI can listen and control your screen"
            voiceMuted -> "Slide-X AI voice listening is muted - Tap Unmute to listen again"
            else -> "Slide-X AI is ready to listen your voice and control your screen"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_slidex)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(0, if (voiceMuted) "Unmute" else "Mute", toggleMuteIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "slidex_agent_channel"
        const val NOTIFICATION_ID = 4102
        const val ACTION_START = "com.slidex.android.action.START"
        const val ACTION_STOP = "com.slidex.android.action.STOP"
        const val ACTION_TOGGLE_MUTE = "com.slidex.android.action.TOGGLE_MUTE"
        const val ACTION_RUN_TEXT = "com.slidex.android.action.RUN_TEXT"
        const val EXTRA_COMMAND = "extra_command"

        private val STOP_SERVICE_KEYWORDS = setOf(
            "stop", "stop listening", "stop slide x", "shut down", "exit",
            "sunna band karo", "slide x band karo", "band ho jao",
            "सुनना बंद करो", "स्लाइड एक्स बंद करो", "बंद हो जाओ", "स्टॉप", "एग्जिट"
        )
        private val CANCEL_TASK_KEYWORDS = setOf(
            "cancel", "halt", "abort", "never mind", "nevermind", "stop working", "stop task",
            "ruko", "ruk jao", "ruk ja", "rok do", "roko", "rehne do", "rahne do",
            "chhod do", "chhodo", "cancel karo", "stop karo", "radd karo", "kaam roko", "mat karo",
            "रुको", "रुक जाओ", "रुक जा", "रोक दो", "रोको", "रहने दो",
            "छोड़ दो", "छोडो", "रद्द करो", "कैंसल", "कैंसल करो", "काम रोको", "मत करो"
        )

        @Volatile
        var instance: SlideXForegroundService? = null
            private set

        private val _agentEvent = MutableStateFlow<AgentEvent>(AgentEvent.Idle)
        val agentEvent: StateFlow<AgentEvent> = _agentEvent.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, SlideXForegroundService::class.java).apply { action = ACTION_START }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SlideXForegroundService::class.java).apply { action = ACTION_STOP }
            try {
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun clearStaleConfigError() {
            val cur = _agentEvent.value
            if (cur is AgentEvent.Failed && cur.error.contains("Configure an AI provider", ignoreCase = true)) {
                _agentEvent.value = AgentEvent.Idle
            }
        }
    }
}
