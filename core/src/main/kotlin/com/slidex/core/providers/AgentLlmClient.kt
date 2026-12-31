package com.slidex.core.providers

import com.slidex.core.model.AgentAction
import com.slidex.core.model.AudioCommandResult
import com.slidex.core.model.ConnectionTestResult
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.model.ScreenSnapshot

/**
 * Common multi-provider abstraction layer normalizing all cloud and local LLM endpoints.
 */
interface AgentLlmClient {
    suspend fun nextAction(
        config: ProviderConfig,
        command: String,
        snapshot: ScreenSnapshot,
        history: List<String>,
        includeScreenshot: Boolean
    ): AgentAction

    /** True if this provider accepts raw silent WAV audio directly (zero Google SpeechRecognizer beep). */
    fun supportsSilentAudio(providerId: ProviderId): Boolean = false

    /** Model-aware check (excludes Gemma text/vision models under Gemini API that lack audio/wav support). */
    fun supportsSilentAudio(providerId: ProviderId, model: String): Boolean =
        supportsSilentAudio(providerId)

    /** True if this provider can transcribe audio AND return the first screen action in one round-trip. */
    fun supportsSingleHopAudioAction(providerId: ProviderId): Boolean = false

    /** Model-aware single-hop audio check. */
    fun supportsSingleHopAudioAction(providerId: ProviderId, model: String): Boolean =
        supportsSingleHopAudioAction(providerId)

    /** Transcribes a short English, Hindi, or Hinglish WAV clip silently without touching Android SpeechRecognizer. */
    suspend fun transcribeAudio(
        config: ProviderConfig,
        wavBytes: ByteArray
    ): String? = null

    /** Single-hop voice + live screen action (Gemini multimodal). */
    suspend fun nextActionFromAudio(
        config: ProviderConfig,
        wavBytes: ByteArray,
        snapshot: ScreenSnapshot,
        includeScreenshot: Boolean
    ): AudioCommandResult? = null

    suspend fun testConnection(config: ProviderConfig): ConnectionTestResult

    /**
     * Fetches all agent-capable (chat/reasoning/vision) models available for this provider key/URL.
     * Excludes image generation, video generation, audio/TTS/STT, embedding, rerank, and moderation models.
     */
    suspend fun listModels(config: ProviderConfig): List<String>
}
