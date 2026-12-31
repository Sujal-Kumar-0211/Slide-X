package com.slidex.android.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.slidex.core.audio.WavEncoder
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Completely silent 16kHz mono PCM16 AudioRecord capture with mobile-tuned adaptive VAD.
 * Prioritizes AudioSource.MIC (full hardware AGC) with safe VOICE_RECOGNITION fallback so normal
 * conversational volume is always captured without random beeps or phone stream muting.
 */
class SilentAudioCapture(
    private val onSpeechStart: () -> Unit = {},
    private val onSpeechLevel: (Float) -> Unit = {},
    private val onSpeechChunk: (streamId: Long, pcmBytes: ByteArray, isStart: Boolean) -> Unit = { _, _, _ -> },
    private val onSpeechCancel: (streamId: Long, notifyHudReset: Boolean) -> Unit = { _, _ -> },
    private val onUtterance: (streamId: Long, voicedMs: Long, pcm16Bytes: ByteArray, wavBytes: ByteArray) -> Unit,
    private val onError: (String) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val epoch = AtomicInteger(0)
    private val streamSeq = AtomicLong(0L)
    @Volatile
    private var rememberedNoiseFloor = INITIAL_NOISE_FLOOR
    private val recorderSessionLock = Any()
    private val recorderControlLock = Any()

    @Volatile
    private var captureThread: Thread? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null
    @Volatile
    private var running = false

    fun isRunning(): Boolean = running

    @SuppressLint("MissingPermission")
    fun start() {
        stop()
        val myEpoch = epoch.incrementAndGet()
        running = true
        val thread = Thread({
            runLoop(myEpoch)
        }, "SlideX-SilentVad").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
        }
        captureThread = thread
        thread.start()
    }

    fun stop() {
        running = false
        epoch.incrementAndGet()
        // Unblock native AudioRecord.read() immediately without waiting for the hardware buffer
        synchronized(recorderControlLock) {
            val rec = activeRecorder
            if (rec != null) {
                try {
                    if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        rec.stop()
                    }
                } catch (_: Exception) {
                }
            }
        }
        val t = captureThread
        captureThread = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.interrupt()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufferSize = maxOf(minBuf * 2, FRAME_BYTES * 16)
        // Standard MIC retains healthy AGC gain on OEM phones where VOICE_RECOGNITION is -15dB quieter.
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        for (src in sources) {
            val rec = try {
                AudioRecord(
                    src,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            } catch (_: Exception) {
                null
            }
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            try {
                rec?.release()
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun runLoop(myEpoch: Int) {
        synchronized(recorderSessionLock) {
            if (!running || epoch.get() != myEpoch) return
            val recorder = createRecorder()
            if (recorder == null) {
                if (running && epoch.get() == myEpoch) {
                    running = false
                    mainHandler.post {
                        if (epoch.get() == myEpoch) {
                            onError("Microphone unavailable for silent listening.")
                        }
                    }
                }
                return
            }
            if (!running || epoch.get() != myEpoch) {
                try { recorder.release() } catch (_: Exception) {}
                return
            }
            try {
                synchronized(recorderControlLock) {
                    if (!running || epoch.get() != myEpoch) {
                        try { recorder.release() } catch (_: Exception) {}
                        return
                    }
                    activeRecorder = recorder
                }
                recorder.startRecording()
            } catch (_: Exception) {
                synchronized(recorderControlLock) {
                    if (activeRecorder === recorder) activeRecorder = null
                }
                try { recorder.release() } catch (_: Exception) {}
                if (running && epoch.get() == myEpoch) {
                    running = false
                    mainHandler.post {
                        if (epoch.get() == myEpoch) {
                            onError("Could not start silent microphone capture.")
                        }
                    }
                }
                return
            }

            val frame = ShortArray(FRAME_SAMPLES)
            val preRoll = ArrayDeque<ByteArray>(PRE_ROLL_FRAMES + ONSET_FRAMES)
            val utteranceOut = ByteArrayOutputStream(FRAME_BYTES * 160)
            val streamBatchOut = ByteArrayOutputStream(FRAME_BYTES * STREAM_BATCH_FRAMES)
            var streamStarted = false
            var streamPendingFrames = 0
            var activeStreamId = 0L

            var noiseFloor = rememberedNoiseFloor.coerceIn(MIN_NOISE_FLOOR, 320.0)
            var quietWarmupCount = 0
            var totalBootFrames = 0
            var inSpeech = false
            var onsetFrames = 0
            var onsetGapFrames = 0
            var silenceFrames = 0
            var totalFrames = 0
            var voicedFrames = 0
            var steadyMinRms = Double.MAX_VALUE
            var steadyMaxRms = 0.0
            var onsetNotified = false
            var lastLevelPostAtMs = 0L

            try {
                while (running && epoch.get() == myEpoch && !Thread.currentThread().isInterrupted) {
                    val read = try {
                        recorder.read(frame, 0, FRAME_SAMPLES)
                    } catch (_: Exception) {
                        break
                    }
                    if (read <= 0) {
                        if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                            break
                        }
                        continue
                    }

                    val rms = WavEncoder.computeRms(frame, read)
                    val pcmChunk = shortsToLittleEndianBytes(frame, read)

                    if (!inSpeech) {
                        totalBootFrames++
                        val warmupCeiling = maxOf(noiseFloor * 2.2, 300.0)
                        if (quietWarmupCount < WARMUP_FRAMES && rms <= warmupCeiling) {
                            noiseFloor = ((noiseFloor * quietWarmupCount) + rms) / (quietWarmupCount + 1)
                            noiseFloor = noiseFloor.coerceIn(MIN_NOISE_FLOOR, 300.0)
                            rememberedNoiseFloor = noiseFloor
                            quietWarmupCount++
                        }
                        val startThresh = maxOf(MIN_START_RMS, noiseFloor * START_MULTIPLIER)
                        val keepThresh = maxOf(MIN_KEEP_RMS, noiseFloor * KEEP_MULTIPLIER)
                        val quietCeiling = maxOf(noiseFloor * 1.50, INITIAL_NOISE_FLOOR * 1.75)
                            .coerceAtMost(startThresh * 0.90)
                        if (rms >= startThresh && totalBootFrames >= MIN_BOOT_FRAMES) {
                            onsetFrames++
                            onsetGapFrames = 0
                            preRoll.addLast(pcmChunk)
                            while (preRoll.size > PRE_ROLL_FRAMES + ONSET_FRAMES) preRoll.removeFirst()

                            if (onsetFrames >= ONSET_FRAMES) {
                                inSpeech = true
                                activeStreamId = streamSeq.incrementAndGet()
                                silenceFrames = 0
                                totalFrames = 0
                                voicedFrames = onsetFrames
                                steadyMinRms = rms
                                steadyMaxRms = rms
                                onsetNotified = false
                                utteranceOut.reset()
                                streamBatchOut.reset()
                                streamStarted = false
                                streamPendingFrames = 0
                                for (chunk in preRoll) {
                                    utteranceOut.write(chunk)
                                    streamBatchOut.write(chunk)
                                    totalFrames++
                                }
                                preRoll.clear()
                                val preBytes = streamBatchOut.toByteArray()
                                streamBatchOut.reset()
                                if (preBytes.isNotEmpty()) {
                                    streamStarted = true
                                    onSpeechChunk(activeStreamId, preBytes, true)
                                }
                            }
                        } else if (onsetFrames > 0 && onsetGapFrames < 2 && rms >= keepThresh * 0.90) {
                            // Allow brief consonant dips during speech onset without losing opening words.
                            onsetGapFrames++
                            preRoll.addLast(pcmChunk)
                            while (preRoll.size > PRE_ROLL_FRAMES + ONSET_FRAMES) preRoll.removeFirst()
                        } else {
                            onsetFrames = 0
                            onsetGapFrames = 0
                            if (rms < noiseFloor) {
                                noiseFloor = ((noiseFloor * 0.85) + (rms * 0.15))
                                    .coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
                                rememberedNoiseFloor = noiseFloor
                            } else if (rms <= quietCeiling) {
                                noiseFloor = ((noiseFloor * 0.985) + (rms * 0.015))
                                    .coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
                                rememberedNoiseFloor = noiseFloor
                            }
                            preRoll.addLast(pcmChunk)
                            while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
                        }
                    } else {
                        utteranceOut.write(pcmChunk)
                        streamBatchOut.write(pcmChunk)
                        streamPendingFrames++
                        if (streamPendingFrames >= STREAM_BATCH_FRAMES) {
                            val batch = streamBatchOut.toByteArray()
                            streamBatchOut.reset()
                            streamPendingFrames = 0
                            onSpeechChunk(activeStreamId, batch, !streamStarted)
                            streamStarted = true
                        }
                        totalFrames++
                        if (rms < steadyMinRms) steadyMinRms = rms
                        if (rms > steadyMaxRms) steadyMaxRms = rms
                        val keepThresh = maxOf(MIN_KEEP_RMS, noiseFloor * KEEP_MULTIPLIER)
                        if (rms >= keepThresh) {
                            voicedFrames++
                            silenceFrames = 0
                            if (!onsetNotified && voicedFrames >= ONSET_FRAMES + 1) {
                                onsetNotified = true
                                val initialLevel = normalizeRmsLevel(rms, keepThresh, noiseFloor)
                                lastLevelPostAtMs = System.currentTimeMillis()
                                mainHandler.post {
                                    if (running && epoch.get() == myEpoch) {
                                        onSpeechStart()
                                        onSpeechLevel(initialLevel)
                                    }
                                }
                            }
                        } else {
                            silenceFrames++
                        }

                        if (onsetNotified) {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastLevelPostAtMs >= LEVEL_UPDATE_INTERVAL_MS) {
                                lastLevelPostAtMs = nowMs
                                val liveLevel = normalizeRmsLevel(rms, keepThresh, noiseFloor)
                                mainHandler.post {
                                    if (running && epoch.get() == myEpoch) {
                                        onSpeechLevel(liveLevel)
                                    }
                                }
                            }
                        }

                        // Break out if a steady mechanical drone (e.g. fan/AC turning on) locks VAD without syllabic modulation.
                        val steadyDroneDetected = totalFrames >= STEADY_DRONE_CHECK_FRAMES &&
                            silenceFrames == 0 &&
                            steadyMinRms > 0.0 &&
                            steadyMaxRms < maxOf(340.0, noiseFloor * 2.5) &&
                            steadyMaxRms <= steadyMinRms * 1.38

                        val neededSilenceFrames = requiredEndSilenceFrames(voicedFrames)
                        val doneBySilence = silenceFrames >= neededSilenceFrames
                        val doneByMaxLen = totalFrames >= MAX_UTTERANCE_FRAMES
                        if (steadyDroneDetected || doneBySilence || doneByMaxLen) {
                            if (steadyDroneDetected) {
                                noiseFloor = ((steadyMinRms + steadyMaxRms) * 0.5)
                                    .coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
                                rememberedNoiseFloor = noiseFloor
                            }
                            val finishedStreamId = activeStreamId
                            val spokenMs = voicedFrames * FRAME_MS.toLong()
                            val wasNotified = onsetNotified
                            val hadStream = streamStarted
                            val validUtterance = !steadyDroneDetected &&
                                voicedFrames >= MIN_VOICED_FRAMES &&
                                totalFrames >= MIN_TOTAL_FRAMES
                            if (validUtterance && streamBatchOut.size() > 0) {
                                val rem = streamBatchOut.toByteArray()
                                onSpeechChunk(finishedStreamId, rem, !streamStarted)
                            }
                            val pcmBytes = if (validUtterance) utteranceOut.toByteArray() else null
                            inSpeech = false
                            activeStreamId = 0L
                            onsetFrames = 0
                            onsetGapFrames = 0
                            silenceFrames = 0
                            totalFrames = 0
                            voicedFrames = 0
                            steadyMinRms = Double.MAX_VALUE
                            steadyMaxRms = 0.0
                            onsetNotified = false
                            utteranceOut.reset()
                            streamBatchOut.reset()
                            streamStarted = false
                            streamPendingFrames = 0
                            preRoll.clear()

                            if (pcmBytes != null && running && epoch.get() == myEpoch) {
                                val wavBytes = WavEncoder.encodePcm16Mono(pcmBytes, SAMPLE_RATE_HZ)
                                mainHandler.post {
                                    if (running && epoch.get() == myEpoch) {
                                        onUtterance(finishedStreamId, spokenMs, pcmBytes, wavBytes)
                                    }
                                }
                            } else if ((wasNotified || hadStream) && running && epoch.get() == myEpoch) {
                                mainHandler.post {
                                    if (running && epoch.get() == myEpoch) {
                                        onSpeechCancel(finishedStreamId, wasNotified)
                                    }
                                }
                            }
                        }
                    }
                }
            } finally {
                synchronized(recorderControlLock) {
                    if (activeRecorder === recorder) activeRecorder = null
                    try {
                        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            recorder.stop()
                        }
                    } catch (_: Exception) {
                    }
                    try {
                        recorder.release()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    /**
     * Expands pause patience automatically as spoken commands grow longer so natural breaths or
     * phrasing gaps never cut off mid-sentence while short 1-2 word commands still fire fast.
     */
    private fun requiredEndSilenceFrames(voicedFrames: Int): Int {
        if (voicedFrames <= SHORT_SPEECH_VOICED_FRAMES) return END_SILENCE_SHORT_FRAMES
        if (voicedFrames >= LONG_SPEECH_VOICED_FRAMES) return END_SILENCE_LONG_FRAMES
        val progress = (voicedFrames - SHORT_SPEECH_VOICED_FRAMES).toFloat() /
            (LONG_SPEECH_VOICED_FRAMES - SHORT_SPEECH_VOICED_FRAMES)
        return END_SILENCE_SHORT_FRAMES +
            ((END_SILENCE_LONG_FRAMES - END_SILENCE_SHORT_FRAMES) * progress).toInt()
    }

    private fun normalizeRmsLevel(rms: Double, keepThresh: Double, noiseFloor: Double): Float {
        val span = maxOf(420.0, noiseFloor * 4.2 + 520.0)
        val ratio = ((rms - keepThresh).coerceAtLeast(0.0) / span).coerceIn(0.0, 1.0)
        return (0.28f + 0.72f * kotlin.math.sqrt(ratio).toFloat()).coerceIn(0.28f, 1.0f)
    }

    private fun shortsToLittleEndianBytes(samples: ShortArray, count: Int): ByteArray {
        val out = ByteArray(count * 2)
        var j = 0
        for (i in 0 until count) {
            val s = samples[i].toInt()
            out[j++] = (s and 0xFF).toByte()
            out[j++] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val FRAME_MS = 20
        private const val FRAME_SAMPLES = 320 // 20ms at 16kHz
        private const val FRAME_BYTES = FRAME_SAMPLES * 2
        private const val PRE_ROLL_FRAMES = 28 // 560ms pre-roll preserves soft/early opening words
        private const val ONSET_FRAMES = 2 // 40ms ultra-responsive speech onset confirmation
        private const val MIN_BOOT_FRAMES = 2 // 40ms instant ready-to-speak guard
        private const val SHORT_SPEECH_VOICED_FRAMES = 32 // ~0.64s active speech threshold
        private const val LONG_SPEECH_VOICED_FRAMES = 65 // ~1.30s+ multi-clause speech threshold
        private const val END_SILENCE_SHORT_FRAMES = 22 // 440ms end-of-speech pause for crisp short commands
        private const val END_SILENCE_LONG_FRAMES = 40 // 800ms pause tolerance for longer commands
        private const val MIN_VOICED_FRAMES = 4 // 80ms minimum actual voiced speech
        private const val MIN_TOTAL_FRAMES = 6 // 120ms minimum buffer sanity
        private const val STEADY_DRONE_CHECK_FRAMES = 200 // 4.0s non-modulating steady noise cutoff
        private const val MAX_UTTERANCE_FRAMES = 900 // 18.0s maximum utterance
        private const val STREAM_BATCH_FRAMES = 3 // 60ms chunks streamed live to offline STT
        private const val WARMUP_FRAMES = 8 // 160ms quiet-only noise floor calibration
        private const val INITIAL_NOISE_FLOOR = 120.0
        private const val MIN_NOISE_FLOOR = 50.0
        private const val MAX_NOISE_FLOOR = 900.0
        private const val MIN_START_RMS = 155.0
        private const val MIN_KEEP_RMS = 105.0
        private const val START_MULTIPLIER = 1.72
        private const val KEEP_MULTIPLIER = 1.32
        private const val LEVEL_UPDATE_INTERVAL_MS = 45L
    }
}
