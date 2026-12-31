package com.slidex.android.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.slidex.core.language.CommandAddressSanitizer
import com.slidex.core.language.CommandLanguageGate
import java.util.concurrent.Executors

/**
 * 100% Google-SpeechRecognizer-free, beep-free, ultra-low-latency voice controller for Slide-X:
 *
 * - Idle waiting ALWAYS uses [SilentAudioCapture] (raw 16kHz PCM16 AudioRecord + mobile-tuned VAD):
 *   * HUD stays calmly on "Ready" in silence.
 *   * As user speaks, HUD switches to "Listening" (animated soundwaves) while PCM frames stream live
 *     to [OfflineVoskEngine] so end-of-speech transcription finishes in ~15-25ms.
 *
 * - On utterance completion:
 *   1. Deterministic fast-path commands (Open App, Back, Home, Scroll, Tap label, Type, Stop/Cancel)
 *      short-circuit immediately in <30ms with 0 network round-trips across ALL providers.
 *   2. Providers with native audio support (Gemini multimodal, OpenAI, Groq) receive raw WAV
 *      directly for non-fast-path commands so English, Hindi, and Hinglish transcribe accurately
 *      instead of being distorted by the US-English offline Vosk model.
 *   3. Non-audio providers (Gemma under Gemini API, OpenRouter, NVIDIA, Anthropic, Ollama, etc.)
 *      execute immediately from streamed offline Vosk decoding.
 */
class VoiceCommandController(
    private val context: Context,
    private val voskEngine: OfflineVoskEngine,
    private val useSilentNativeAudio: () -> Boolean,
    private val isNativeSingleHopAudio: () -> Boolean = useSilentNativeAudio,
    private val canInstantFastRoute: (String) -> Boolean = { false },
    private val isWorkBusy: () -> Boolean,
    private val onResult: (String) -> Unit,
    private val onAudioUtterance: (ByteArray) -> Unit,
    private val onListeningHudChange: (Boolean) -> Unit = {},
    private val onSpeechLevel: (Float) -> Unit = {},
    private val onStateChange: (Boolean) -> Unit,
    private val onFatalError: (String) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sttExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SlideX-OfflineStt").apply { isDaemon = true }
    }
    private val warmExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SlideX-VoskWarm").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
    }
    @Volatile
    private var activeCaptureStreamId = 0L
    private var currentStreamId = 0L
    private var currentStreamPcmBytes = 0

    private val silentCapture = SilentAudioCapture(
        onSpeechStart = {
            if (keepAlive && !pausedForAction && !isWorkBusy()) {
                onListeningHudChange(true)
                onStateChange(true)
            }
        },
        onSpeechLevel = { level ->
            if (keepAlive && !pausedForAction && !isWorkBusy()) {
                onSpeechLevel(level)
            }
        },
        onSpeechChunk = { sid, pcmBytes, isStart ->
            if (keepAlive && !pausedForAction && !isWorkBusy()) {
                if (isStart || sid != currentStreamId) {
                    currentStreamId = sid
                    currentStreamPcmBytes = pcmBytes.size
                } else {
                    currentStreamPcmBytes += pcmBytes.size
                }
                activeCaptureStreamId = sid
                val useNativeAudio = isNativeSingleHopAudio() || useSilentNativeAudio()
                if (useNativeAudio && (!voskEngine.isModelLoaded() || currentStreamPcmBytes > FAST_PATH_MAX_PCM_BYTES)) {
                    return@SilentAudioCapture
                }
                val epochSnap = sttEpoch
                try {
                    sttExecutor.execute {
                        if (epochSnap == sttEpoch && keepAlive && !pausedForAction && !isWorkBusy()) {
                            voskEngine.feedStreamChunk(sid, pcmBytes, isStart)
                        }
                    }
                } catch (_: Exception) {
                }
            }
        },
        onSpeechCancel = { sid, notifyHudReset ->
            try {
                sttExecutor.execute { voskEngine.cancelStream(sid) }
            } catch (_: Exception) {
            }
            if (notifyHudReset && keepAlive && !pausedForAction && !isWorkBusy()) {
                onListeningHudChange(false)
                onStateChange(false)
            }
        },
        onUtterance = { sid, voicedMs, pcm16Bytes, wavBytes ->
            handleSilentUtterance(sid, voicedMs, pcm16Bytes, wavBytes)
        },
        onError = { msg ->
            if (keepAlive && !pausedForAction && !isWorkBusy()) {
                onListeningHudChange(false)
                notifyFatalOnce(msg)
            }
        }
    )

    @Volatile
    private var keepAlive = false
    @Volatile
    private var pausedForAction = false
    @Volatile
    private var fatalNotified = false
    @Volatile
    private var sttEpoch = 0

    private var restartRunnable: Runnable? = null

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun startContinuous(@Suppress("UNUSED_PARAMETER") localeTag: String = "en-US") {
        runOnMain {
            if (keepAlive && !pausedForAction && !isWorkBusy() && silentCapture.isRunning()) {
                warmVoskIfNeeded()
                return@runOnMain
            }
            keepAlive = true
            pausedForAction = false
            fatalNotified = false
            sttEpoch++
            cancelScheduledRestart()
            warmVoskIfNeeded()
            if (!isWorkBusy()) {
                beginSilentListening()
            } else {
                pausedForAction = true
                silentCapture.stop()
                onListeningHudChange(false)
                onStateChange(false)
            }
        }
    }

    /** Immediately locks voice capture OFF while AI is Working or stopped. */
    fun pauseForAction() {
        runOnMain {
            pausedForAction = true
            sttEpoch++
            cancelScheduledRestart()
            silentCapture.stop()
            val sid = activeCaptureStreamId
            try {
                sttExecutor.execute { voskEngine.cancelStream(sid) }
            } catch (_: Exception) {
            }
            onListeningHudChange(false)
            onStateChange(false)
        }
    }

    /** Locks mic OFF synchronously right before AI takes over, avoiding a READY flicker frame. */
    private fun lockMicForDispatch() {
        pausedForAction = true
        sttEpoch++
        cancelScheduledRestart()
        silentCapture.stop()
        onStateChange(false)
    }

    fun resumeIfAlive() {
        runOnMain {
            if (!keepAlive || isWorkBusy()) return@runOnMain
            pausedForAction = false
            warmVoskIfNeeded()
            if (silentCapture.isRunning()) return@runOnMain
            scheduleSilentRestart(delayMs = RESUME_DELAY_MS)
        }
    }

    /** Re-evaluates silent listening when active provider changes while idle. */
    fun refreshMode(@Suppress("UNUSED_PARAMETER") localeTag: String = "en-US") {
        runOnMain {
            warmVoskIfNeeded()
            if (!keepAlive || pausedForAction || isWorkBusy()) return@runOnMain
            if (silentCapture.isRunning()) return@runOnMain
            fatalNotified = false
            beginSilentListening()
        }
    }

    fun stop() {
        runOnMain {
            keepAlive = false
            pausedForAction = false
            sttEpoch++
            cancelScheduledRestart()
            silentCapture.stop()
            onListeningHudChange(false)
            onStateChange(false)
        }
    }

    fun destroy() {
        runOnMain {
            keepAlive = false
            pausedForAction = false
            sttEpoch++
            cancelScheduledRestart()
            silentCapture.stop()
            onListeningHudChange(false)
            onStateChange(false)
        }
        sttExecutor.shutdownNow()
        warmExecutor.shutdownNow()
    }

    private fun warmVoskIfNeeded() {
        if (voskEngine.isModelLoaded()) return
        // Warm Vosk on its own dedicated thread so speech streaming & utterance dispatch NEVER block behind model load.
        try {
            warmExecutor.execute {
                voskEngine.warmModel()
                val err = voskEngine.lastError
                if (!err.isNullOrBlank() && !useSilentNativeAudio()) {
                    mainHandler.post {
                        if (keepAlive && !isWorkBusy()) {
                            notifyFatalOnce(err)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun beginSilentListening() {
        if (!keepAlive || pausedForAction || isWorkBusy()) return
        if (!hasMicPermission()) {
            keepAlive = false
            onListeningHudChange(false)
            onStateChange(false)
            notifyFatalOnce("Allow Microphone permission for voice commands.")
            return
        }
        if (!silentCapture.isRunning()) {
            silentCapture.start()
        }
        onListeningHudChange(false)
        onStateChange(false)
    }

    private fun handleSilentUtterance(
        streamId: Long,
        voicedMs: Long,
        pcm16Bytes: ByteArray,
        wavBytes: ByteArray
    ) {
        if (!keepAlive || pausedForAction || isWorkBusy()) {
            try {
                sttExecutor.execute { voskEngine.cancelStream(streamId) }
            } catch (_: Exception) {
            }
            return
        }

        val useNativeAudio = isNativeSingleHopAudio() || useSilentNativeAudio()
        // Real-time zero-Vosk dispatch on native-audio providers (Gemini, OpenAI, Groq, OpenRouter-Gemini):
        // Non-trivial commands (>950ms voiced speech or >2.0s buffer) or utterances while Vosk is warming
        // skip local US-English Vosk completely so early Hindi/Hinglish words are NEVER dropped or hijacked!
        if (useNativeAudio && wavBytes.size >= 100 &&
            (!voskEngine.isModelLoaded() ||
                voicedMs > NATIVE_FAST_PATH_MAX_VOICED_MS ||
                pcm16Bytes.size > FAST_PATH_MAX_PCM_BYTES)
        ) {
            if (streamId > 0L) {
                try {
                    sttExecutor.execute { voskEngine.cancelStream(streamId) }
                } catch (_: Exception) {
                }
            }
            lockMicForDispatch()
            onAudioUtterance(wavBytes)
            if (!isWorkBusy() && keepAlive && pausedForAction) {
                onListeningHudChange(false)
                scheduleResumeFromRejectedTurn(delayMs = POST_EMPTY_RESTART_DELAY_MS)
            }
            return
        }

        // Keep "Listening" soundwaves settling gently while finishing streamed local decode (~15-25ms).
        onSpeechLevel(0.24f)
        val myEpoch = sttEpoch
        try {
            sttExecutor.execute {
                val transcript = voskEngine.finishStream(streamId, pcm16Bytes)?.trim().orEmpty()
                val err = if (transcript.isEmpty()) voskEngine.lastError else null
                val addressed = CommandAddressSanitizer.sanitize(transcript)
                val effectiveTranscript = addressed.command
                val nicknameOnly = addressed.isNicknameOnly
                val validCommand = !nicknameOnly &&
                    effectiveTranscript.isNotEmpty() &&
                    CommandLanguageGate.evaluate(effectiveTranscript).allowed
                val rawWordCount = transcript.split(' ').count { it.isNotBlank() }
                // Never let US-English Vosk hijack longer mixed-language audio with only 1-2 trailing English words.
                val partialHijackRisk = useNativeAudio && (
                    (voicedMs >= 680L && rawWordCount <= 1) ||
                        (voicedMs >= 880L && rawWordCount <= 2)
                    )
                val instantLocal = validCommand && !partialHijackRisk && canInstantFastRoute(effectiveTranscript)
                mainHandler.post {
                    if (myEpoch != sttEpoch || !keepAlive || pausedForAction || isWorkBusy()) {
                        return@post
                    }
                    // Ignore affectionate nickname-only greetings ("Hey Slide-X", "Yo Slide-X") with zero reaction.
                    if (nicknameOnly) {
                        onListeningHudChange(false)
                        onStateChange(false)
                        if (!silentCapture.isRunning()) {
                            scheduleSilentRestart(delayMs = RESUME_DELAY_MS)
                        }
                        return@post
                    }
                    // 1. Deterministic local fast-path executes immediately in <25ms across ALL providers!
                    if (instantLocal) {
                        lockMicForDispatch()
                        onResult(effectiveTranscript)
                        if (!isWorkBusy() && keepAlive && pausedForAction) {
                            onListeningHudChange(false)
                            scheduleResumeFromRejectedTurn(delayMs = POST_EMPTY_RESTART_DELAY_MS)
                        }
                        return@post
                    }

                    // 2. Native audio providers receive raw WAV for non-fast-path, Hindi, Hinglish, and typing commands.
                    if (useNativeAudio && wavBytes.size >= 100) {
                        lockMicForDispatch()
                        onAudioUtterance(wavBytes)
                        if (!isWorkBusy() && keepAlive && pausedForAction) {
                            onListeningHudChange(false)
                            scheduleResumeFromRejectedTurn(delayMs = POST_EMPTY_RESTART_DELAY_MS)
                        }
                        return@post
                    }

                    // 3. Non-audio providers (Gemma, Anthropic, NVIDIA, Ollama, etc.):
                    //    use streamed offline Vosk immediately in 1 hop.
                    if (validCommand) {
                        lockMicForDispatch()
                        onResult(effectiveTranscript)
                        if (!isWorkBusy() && keepAlive && pausedForAction) {
                            onListeningHudChange(false)
                            scheduleResumeFromRejectedTurn(delayMs = POST_EMPTY_RESTART_DELAY_MS)
                        }
                    } else {
                        if (!err.isNullOrBlank()) {
                            onListeningHudChange(false)
                            onStateChange(false)
                            notifyFatalOnce(err)
                            return@post
                        }
                        onListeningHudChange(false)
                        onStateChange(false)
                        if (!silentCapture.isRunning()) {
                            scheduleSilentRestart(delayMs = RESUME_DELAY_MS)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            onListeningHudChange(false)
            onStateChange(false)
            if (!silentCapture.isRunning()) {
                scheduleSilentRestart(delayMs = RESUME_DELAY_MS)
            }
        }
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun notifyFatalOnce(message: String) {
        if (!fatalNotified) {
            fatalNotified = true
            onFatalError(message)
        }
    }

    private fun scheduleResumeFromRejectedTurn(delayMs: Long) {
        if (!keepAlive || isWorkBusy()) return
        cancelScheduledRestart()
        val r = Runnable {
            if (!keepAlive || isWorkBusy()) return@Runnable
            pausedForAction = false
            beginSilentListening()
        }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun scheduleSilentRestart(delayMs: Long) {
        if (!keepAlive || pausedForAction || isWorkBusy()) return
        cancelScheduledRestart()
        val r = Runnable { beginSilentListening() }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelScheduledRestart() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private companion object {
        const val POST_EMPTY_RESTART_DELAY_MS = 180L
        const val RESUME_DELAY_MS = 20L
        // 2.0s of 16kHz mono PCM16 (including 560ms pre-roll + silence) for compact local fast-path commands
        const val FAST_PATH_MAX_PCM_BYTES = 64_000
        // Multi-word / Hinglish commands above ~0.95s voiced speech bypass US-English Vosk straight to native audio AI
        const val NATIVE_FAST_PATH_MAX_VOICED_MS = 950L
    }
}
