package com.slidex.core.providers

import com.slidex.core.model.AgentAction
import com.slidex.core.model.ConnectionTestResult
import com.slidex.core.model.ProviderConfig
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

    suspend fun testConnection(config: ProviderConfig): ConnectionTestResult

    /**
     * Fetches all agent-capable (chat/reasoning/vision) models available for this provider key/URL.
     * Excludes image generation, video generation, audio/TTS/STT, embedding, rerank, and moderation models.
     */
    suspend fun listModels(config: ProviderConfig): List<String>
}
