package com.slidex.android.service

import android.content.Context
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * 100% offline, zero-sound, zero-Google-SpeechRecognizer on-device English transcriber powered by Vosk.
 * Extracts the bundled small English acoustic model once into internal filesDir and decodes 16kHz PCM16 buffers.
 */
class OfflineVoskEngine(context: Context) {
    private val appContext = context.applicationContext
    private val modelLock = Any()
    private val recLock = Any()

    @Volatile
    private var model: Model? = null

    private var streamId: Long = -1L
    private var streamRec: Recognizer? = null
    private val streamSb = StringBuilder()

    @Volatile
    var lastError: String? = null
        private set

    /** Extracts the bundled zip model on startup without allocating native acoustic RAM until needed. */
    fun ensureExtracted(): File? {
        synchronized(modelLock) {
            return extractModelDirLocked()
        }
    }

    /** Returns true once the native Vosk acoustic model is resident in memory. */
    fun isModelLoaded(): Boolean = model != null

    /** Preloads the native Vosk acoustic model in memory so first utterance decodes instantaneously. */
    fun warmModel(): Boolean {
        return ensureModel() != null
    }

    /**
     * Streams live PCM16 speech chunks into an active Vosk Recognizer on the STT thread while
     * the user is still speaking, so utterance completion needs only a minimal tail flush (<20ms).
     */
    fun feedStreamChunk(id: Long, pcm16Bytes: ByteArray, isStart: Boolean) {
        if (pcm16Bytes.isEmpty()) return
        val loaded = model ?: if (isStart) ensureModel() else null
        if (loaded == null) return
        synchronized(recLock) {
            try {
                if (isStart) {
                    closeStreamLocked()
                    streamRec = Recognizer(loaded, SAMPLE_RATE_HZ)
                    streamId = id
                    streamSb.setLength(0)
                }
                val rec = streamRec
                if (streamId == id && rec != null) {
                    var offset = 0
                    while (offset < pcm16Bytes.size) {
                        val len = minOf(CHUNK_BYTES, pcm16Bytes.size - offset)
                        val chunk = if (offset == 0 && len == pcm16Bytes.size) {
                            pcm16Bytes
                        } else {
                            pcm16Bytes.copyOfRange(offset, offset + len)
                        }
                        if (rec.acceptWaveForm(chunk, len)) {
                            appendJsonText(streamSb, rec.result)
                        }
                        offset += len
                    }
                }
            } catch (_: Throwable) {
                closeStreamLocked()
            }
        }
    }

    /** Finishes an active streaming decode or seamlessly falls back to full-buffer decode. */
    fun finishStream(id: Long, fallbackPcm16Bytes: ByteArray): String? {
        if (fallbackPcm16Bytes.size < MIN_PCM_BYTES) {
            cancelStream(id)
            return null
        }
        val sb = StringBuilder()
        var decodedViaStream = false
        synchronized(recLock) {
            val rec = streamRec
            if (streamId == id && rec != null) {
                try {
                    val tail = ByteArray(STREAM_TAIL_SILENCE_BYTES)
                    if (rec.acceptWaveForm(tail, tail.size)) {
                        appendJsonText(streamSb, rec.result)
                    }
                    appendJsonText(streamSb, rec.finalResult)
                    sb.append(streamSb)
                    lastError = null
                    decodedViaStream = true
                } catch (t: Throwable) {
                    lastError = "Offline speech decode failed: ${t.message ?: t::class.java.simpleName}"
                    decodedViaStream = true
                } finally {
                    closeStreamLocked()
                }
            }
        }
        if (!decodedViaStream) {
            return transcribePcm16(fallbackPcm16Bytes)
        }
        val text = sb.toString().trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty() || isNoiseHallucination(text)) return null
        return text
    }

    fun cancelStream(id: Long = -1L) {
        synchronized(recLock) {
            if (id < 0L || streamId == id) {
                closeStreamLocked()
            }
        }
    }

    private fun closeStreamLocked() {
        try {
            streamRec?.close()
        } catch (_: Throwable) {
        }
        streamRec = null
        streamId = -1L
        streamSb.setLength(0)
    }

    fun transcribePcm16(pcm16Bytes: ByteArray): String? {
        if (pcm16Bytes.size < MIN_PCM_BYTES) return null
        val loaded = ensureModel() ?: return null
        val sb = StringBuilder()
        synchronized(recLock) {
            var rec: Recognizer? = null
            try {
                rec = Recognizer(loaded, SAMPLE_RATE_HZ)
                var offset = 0
                while (offset < pcm16Bytes.size) {
                    val len = minOf(CHUNK_BYTES, pcm16Bytes.size - offset)
                    val chunk = if (offset == 0 && len == pcm16Bytes.size) {
                        pcm16Bytes
                    } else {
                        pcm16Bytes.copyOfRange(offset, offset + len)
                    }
                    if (rec.acceptWaveForm(chunk, len)) {
                        appendJsonText(sb, rec.result)
                    }
                    offset += len
                }
                // Feed brief trailing silence so short commands always flush the final lattice cleanly.
                val tail = ByteArray(TAIL_SILENCE_BYTES)
                if (rec.acceptWaveForm(tail, tail.size)) {
                    appendJsonText(sb, rec.result)
                }
                appendJsonText(sb, rec.finalResult)
                lastError = null
            } catch (t: Throwable) {
                lastError = "Offline speech decode failed: ${t.message ?: t::class.java.simpleName}"
                return null
            } finally {
                try {
                    rec?.close()
                } catch (_: Throwable) {
                }
            }
        }
        val text = sb.toString().trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty() || isNoiseHallucination(text)) return null
        return text
    }

    private fun ensureModel(): Model? {
        model?.let { return it }
        synchronized(modelLock) {
            model?.let { return it }
            val dir = extractModelDirLocked() ?: return null
            return try {
                try {
                    System.loadLibrary("vosk")
                } catch (_: Throwable) {
                }
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                Model(dir.absolutePath).also {
                    lastError = null
                    model = it
                }
            } catch (t: Throwable) {
                lastError = "Offline voice engine error: ${t.message ?: t::class.java.simpleName}"
                null
            }
        }
    }

    private fun extractModelDirLocked(): File? {
        val targetDir = File(appContext.filesDir, MODEL_DIR_NAME)
        val readyMarker = File(targetDir, READY_MARKER)
        if (readyMarker.exists() && File(targetDir, "conf/mfcc.conf").exists()) {
            return targetDir
        }
        return try {
            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            targetDir.mkdirs()
            val baseCanonical = targetDir.canonicalPath + File.separator
            val buf = ByteArray(16_384)
            appContext.assets.open(ASSET_ZIP_NAME).use { rawStream ->
                ZipInputStream(BufferedInputStream(rawStream)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val rel = entry.name.replace('\\', '/').substringAfter('/', "")
                        if (rel.isNotEmpty()) {
                            val outFile = File(targetDir, rel)
                            val canonicalOut = outFile.canonicalPath
                            if (!canonicalOut.startsWith(baseCanonical)) {
                                throw SecurityException("Unsafe model entry: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val read = zis.read(buf)
                                        if (read <= 0) break
                                        fos.write(buf, 0, read)
                                    }
                                    fos.flush()
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            readyMarker.createNewFile()
            lastError = null
            targetDir
        } catch (t: Throwable) {
            lastError = "Offline voice model unpack failed: ${t.message ?: t::class.java.simpleName}"
            try {
                targetDir.deleteRecursively()
            } catch (_: Throwable) {
            }
            null
        }
    }

    private fun appendJsonText(sb: StringBuilder, json: String?) {
        if (json.isNullOrBlank()) return
        val part = try {
            JSONObject(json).optString("text", "").trim()
        } catch (_: Throwable) {
            ""
        }
        if (part.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(part)
        }
    }

    private fun isNoiseHallucination(text: String): Boolean {
        val norm = text.lowercase().trim()
        if (norm in NOISE_FILLERS) return true
        val words = norm.split(' ').filter { it.isNotBlank() }
        return words.all { it in NOISE_FILLERS }
    }

    private companion object {
        const val ASSET_ZIP_NAME = "vosk-model-small-en-us.zip"
        const val MODEL_DIR_NAME = "vosk-model-en-us-0.15"
        const val READY_MARKER = ".ready_v015"
        const val SAMPLE_RATE_HZ = 16_000f
        const val CHUNK_BYTES = 4096
        const val TAIL_SILENCE_BYTES = 3_200 // 100ms flush for batch fallback decode
        const val STREAM_TAIL_SILENCE_BYTES = 1_600 // 50ms flush after VAD trailing silence
        const val MIN_PCM_BYTES = 1_280 // ~40ms minimal sanity guard

        val NOISE_FILLERS = setOf(
            "a", "an", "the", "uh", "um", "er", "ah", "oh", "hmm", "hm", "huh",
            "yeah", "yea", "yo", "mm", "mhm", "eh", "ha", "so", "to", "of",
            "in", "it", "is", "are", "i", "you", "and", "or", "but"
        )
    }
}
