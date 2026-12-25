package com.slidex.android.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat

/**
 * Continuous hands-free English SpeechRecognizer so the active on-screen cursor listens
 * automatically whenever Slide-X is ON — no floating bubble tap needed.
 * Prefers offline English first, automatically falls back to online English if offline pack is missing,
 * and backs off cleanly on repeated hard errors so it never loops endlessly.
 */
class VoiceCommandController(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onStateChange: (Boolean) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var keepAlive = false
    private var activeLocale = "en-US"
    private var retriedOnline = false
    private var consecutiveHardErrors = 0
    private var restartRunnable: Runnable? = null

    fun startContinuous(localeTag: String) {
        mainHandler.post {
            keepAlive = true
            activeLocale = localeTag.ifBlank { "en-US" }
            consecutiveHardErrors = 0
            retriedOnline = false
            startOnce(preferOffline = true)
        }
    }

    fun pauseForAction() {
        mainHandler.post {
            cancelScheduledRestart()
            stopInternal()
            active = false
            onStateChange(false)
        }
    }

    fun resumeIfAlive() {
        mainHandler.post {
            if (keepAlive) {
                scheduleRestart(delayMs = 280L, preferOffline = !retriedOnline)
            }
        }
    }

    fun stop() {
        mainHandler.post {
            keepAlive = false
            cancelScheduledRestart()
            stopInternal()
            active = false
            onStateChange(false)
        }
    }

    private fun startOnce(preferOffline: Boolean) {
        if (!keepAlive) return
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic || !SpeechRecognizer.isRecognitionAvailable(context)) {
            keepAlive = false
            onStateChange(false)
            return
        }
        cancelScheduledRestart()
        stopInternal()

        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                active = true
                consecutiveHardErrors = 0
                onStateChange(true)
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                active = false
                onStateChange(false)
            }

            override fun onError(error: Int) {
                active = false
                onStateChange(false)
                stopInternal()
                if (!keepAlive) return

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        // Normal silence — keep listening seamlessly
                        scheduleRestart(delayMs = 420L, preferOffline = !retriedOnline)
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> {
                        if (preferOffline && !retriedOnline) {
                            retriedOnline = true
                            scheduleRestart(delayMs = 200L, preferOffline = false)
                        } else {
                            handleHardError()
                        }
                    }
                    else -> {
                        if (preferOffline && !retriedOnline) {
                            retriedOnline = true
                            scheduleRestart(delayMs = 350L, preferOffline = false)
                        } else {
                            handleHardError()
                        }
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                active = false
                consecutiveHardErrors = 0
                onStateChange(false)
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val top = list?.firstOrNull().orEmpty().trim()
                stopInternal()
                if (top.isNotEmpty()) {
                    onResult(top)
                } else if (keepAlive) {
                    scheduleRestart(delayMs = 380L, preferOffline = !retriedOnline)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeLocale)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, activeLocale)
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            sr.startListening(intent)
        } catch (_: Exception) {
            active = false
            onStateChange(false)
            stopInternal()
            handleHardError()
        }
    }

    private fun handleHardError() {
        consecutiveHardErrors++
        if (consecutiveHardErrors >= 6) {
            keepAlive = false
            return
        }
        val backoff = (500L * consecutiveHardErrors).coerceAtMost(3_000L)
        scheduleRestart(delayMs = backoff, preferOffline = false)
    }

    private fun scheduleRestart(delayMs: Long, preferOffline: Boolean) {
        cancelScheduledRestart()
        val r = Runnable { startOnce(preferOffline) }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelScheduledRestart() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private fun stopInternal() {
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }
}
