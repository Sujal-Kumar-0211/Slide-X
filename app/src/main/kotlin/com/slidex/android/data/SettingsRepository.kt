package com.slidex.android.data

import android.content.Context
import com.slidex.core.model.AgentMode
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.model.SafetySettings
import com.slidex.core.providers.ProviderRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(
    context: Context,
    private val vault: VaultStorage
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _activeProviderId = MutableStateFlow(loadActiveProviderId())
    val activeProviderId: StateFlow<ProviderId> = _activeProviderId.asStateFlow()

    private val _safetySettings = MutableStateFlow(loadSafetySettings())
    val safetySettings: StateFlow<SafetySettings> = _safetySettings.asStateFlow()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _accessibilityDisclosureAccepted = MutableStateFlow(
        prefs.getBoolean(KEY_DISCLOSURE_ACCEPTED, false)
    )
    val accessibilityDisclosureAccepted: StateFlow<Boolean> = _accessibilityDisclosureAccepted.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    fun setDisclosureAccepted(accepted: Boolean) {
        prefs.edit().putBoolean(KEY_DISCLOSURE_ACCEPTED, accepted).apply()
        _accessibilityDisclosureAccepted.value = accepted
    }

    fun setActiveProvider(id: ProviderId) {
        prefs.edit().putString(KEY_ACTIVE_PROVIDER, id.wireId).apply()
        _activeProviderId.value = id
    }

    fun getProviderConfig(id: ProviderId): ProviderConfig {
        val spec = ProviderRegistry.get(id)
        val prefix = id.wireId
        return ProviderConfig(
            providerId = id,
            apiKey = vault.getSecret("${prefix}_api_key"),
            baseUrl = vault.getSecret("${prefix}_base_url").ifBlank { spec.defaultBaseUrl },
            model = prefs.getString("${prefix}_model", null).orEmpty().ifBlank { spec.defaultModel },
            region = prefs.getString("${prefix}_region", "us-east-1").orEmpty().ifBlank { "us-east-1" },
            azureApiVersion = prefs.getString("${prefix}_azure_ver", "2024-10-21").orEmpty().ifBlank { "2024-10-21" },
            timeoutMs = prefs.getInt("${prefix}_timeout", 15_000).coerceIn(4_000, 45_000),
            maxRetries = prefs.getInt("${prefix}_retries", 1).coerceIn(0, 3)
        )
    }

    fun saveProviderConfig(config: ProviderConfig) {
        val prefix = config.providerId.wireId
        vault.putSecret("${prefix}_api_key", config.apiKey.trim())
        vault.putSecret("${prefix}_base_url", config.baseUrl.trim())
        prefs.edit()
            .putString("${prefix}_model", config.model.trim())
            .putString("${prefix}_region", config.region.trim())
            .putString("${prefix}_azure_ver", config.azureApiVersion.trim())
            .putInt("${prefix}_timeout", config.timeoutMs.coerceIn(4_000, 45_000))
            .putInt("${prefix}_retries", config.maxRetries.coerceIn(0, 3))
            .apply()
    }

    fun getActiveProviderConfig(): ProviderConfig = getProviderConfig(_activeProviderId.value)

    fun hasKeyOrLocalConfigured(id: ProviderId): Boolean {
        val spec = ProviderRegistry.get(id)
        val cfg = getProviderConfig(id)
        return if (spec.isLocal) cfg.baseUrl.isNotBlank() else cfg.apiKey.isNotBlank()
    }

    fun updateSafetySettings(transform: (SafetySettings) -> SafetySettings) {
        val updated = transform(_safetySettings.value)
        _safetySettings.value = updated
        prefs.edit()
            .putBoolean(KEY_CONFIRM_UNINSTALL, updated.confirmUninstall)
            .putBoolean(KEY_CONFIRM_DELETE, updated.confirmDelete)
            .putBoolean(KEY_CONFIRM_SECURITY, updated.confirmSecurityChanges)
            .putBoolean(KEY_CONFIRM_SEND, updated.confirmSendMessage)
            .putBoolean(KEY_CONFIRM_POST, updated.confirmPublicPost)
            .putBoolean(KEY_GUIDE_OVERLAY, updated.guideOverlayEnabled)
            .putBoolean(KEY_TYPING_RING, updated.typingRingEnabled)
            .putFloat(KEY_CURSOR_SPEED, updated.cursorSpeedMultiplier)
            .putBoolean(KEY_VISION_FALLBACK, updated.visionFallbackEnabled)
            .putString(KEY_VOICE_LOCALE, updated.voiceLocale)
            .putInt(KEY_MAX_STEPS, updated.maxStepsPerCommand)
            .putString(KEY_AGENT_MODE, updated.agentMode.name)
            .putBoolean(KEY_CONTINUOUS_VOICE, updated.continuousVoiceEnabled)
            .apply()
    }

    private fun loadActiveProviderId(): ProviderId =
        ProviderId.fromWireId(prefs.getString(KEY_ACTIVE_PROVIDER, ProviderId.GOOGLE_GEMINI.wireId))

    private fun loadSafetySettings(): SafetySettings = SafetySettings(
        confirmUninstall = prefs.getBoolean(KEY_CONFIRM_UNINSTALL, true),
        confirmDelete = prefs.getBoolean(KEY_CONFIRM_DELETE, true),
        confirmSecurityChanges = prefs.getBoolean(KEY_CONFIRM_SECURITY, true),
        confirmSendMessage = prefs.getBoolean(KEY_CONFIRM_SEND, true),
        confirmPublicPost = prefs.getBoolean(KEY_CONFIRM_POST, true),
        guideOverlayEnabled = prefs.getBoolean(KEY_GUIDE_OVERLAY, true),
        typingRingEnabled = prefs.getBoolean(KEY_TYPING_RING, true),
        cursorSpeedMultiplier = prefs.getFloat(KEY_CURSOR_SPEED, 1.0f).coerceIn(0.6f, 2.0f),
        visionFallbackEnabled = prefs.getBoolean(KEY_VISION_FALLBACK, true),
        voiceLocale = prefs.getString(KEY_VOICE_LOCALE, "en-US") ?: "en-US",
        maxStepsPerCommand = prefs.getInt(KEY_MAX_STEPS, 8).coerceIn(2, 12),
        agentMode = runCatching {
            AgentMode.valueOf(prefs.getString(KEY_AGENT_MODE, AgentMode.AUTO.name) ?: AgentMode.AUTO.name)
        }.getOrDefault(AgentMode.AUTO),
        continuousVoiceEnabled = prefs.getBoolean(KEY_CONTINUOUS_VOICE, false)
    )

    private companion object {
        const val PREFS_NAME = "slidex_settings"
        const val KEY_ACTIVE_PROVIDER = "active_provider"
        const val KEY_DISCLOSURE_ACCEPTED = "accessibility_disclosure_accepted"
        const val KEY_CONFIRM_UNINSTALL = "confirm_uninstall"
        const val KEY_CONFIRM_DELETE = "confirm_delete"
        const val KEY_CONFIRM_SECURITY = "confirm_security"
        const val KEY_CONFIRM_SEND = "confirm_send"
        const val KEY_CONFIRM_POST = "confirm_post"
        const val KEY_GUIDE_OVERLAY = "guide_overlay"
        const val KEY_TYPING_RING = "typing_ring"
        const val KEY_CURSOR_SPEED = "cursor_speed"
        const val KEY_VISION_FALLBACK = "vision_fallback"
        const val KEY_VOICE_LOCALE = "voice_locale"
        const val KEY_MAX_STEPS = "max_steps"
        const val KEY_AGENT_MODE = "agent_mode"
        const val KEY_CONTINUOUS_VOICE = "continuous_voice"
    }
}
