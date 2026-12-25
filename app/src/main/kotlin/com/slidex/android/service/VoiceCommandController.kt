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
 * Low-latency SpeechRecognizer locked strictly to English (en-US / en-IN / en-GB).
 * Prefers offline recognition first; automatically falls back to online English if the phone
 * does not have an offline English language pack downloaded.
 */
class VoiceCommandController(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onStateChange: (Boolean) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var retriedOnline = false

    fun startListening(localeTag: String, preferOffline: Boolean = true) {
        mainHandler.post {
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMic || !SpeechRecognizer.isRecognitionAvailable(context)) {
                onStateChange(false)
                return@post
            }
            if (preferOffline) retriedOnline = false
            stopInternal()

            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    active = true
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
                    // Automatic single online English fallback when offline pack is missing
                    val offlineUnavailable = error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                        error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_CLIENT
                    if (preferOffline && !retriedOnline && offlineUnavailable) {
                        retriedOnline = true
                        startListening(localeTag, preferOffline = false)
                    }
                }

                override fun onResults(results: Bundle?) {
                    active = false
                    onStateChange(false)
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val top = list?.firstOrNull().orEmpty().trim()
                    stopInternal()
                    if (top.isNotEmpty()) onResult(top)
                }

                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag.ifBlank { "en-US" })
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag.ifBlank { "en-US" })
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
            }
        }
    }

    fun stop() {
        mainHandler.post {
            retriedOnline = true
            stopInternal()
            active = false
            onStateChange(false)
        }
    }

    fun isListening(): Boolean = active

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
