package com.slidex.android.data

import android.content.Context
import com.slidex.android.ui.theme.AppThemeMode
import com.slidex.core.model.ProviderConfig
import com.slidex.core.model.ProviderId
import com.slidex.core.model.SafetySettings
import com.slidex.core.providers.ModelCapabilityFilter
import com.slidex.core.providers.ProviderPolicyGuard
import com.slidex.core.providers.ProviderRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

class SettingsRepository(
    context: Context,
    private val vault: VaultStorage
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val configCache = ConcurrentHashMap<ProviderId, ProviderConfig>()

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

    private val _themeMode = MutableStateFlow(
        AppThemeMode.fromWireId(prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.wireId))
    )
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    private val _providerVersion = MutableStateFlow(0)
    val providerVersion: StateFlow<Int> = _providerVersion.asStateFlow()

    fun setThemeMode(mode: AppThemeMode) {
        if (_serviceRunning.value) return
        prefs.edit().putString(KEY_THEME_MODE, mode.wireId).apply()
        _themeMode.value = mode
    }

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    fun setDisclosureAccepted(accepted: Boolean) {
        prefs.edit().putBoolean(KEY_DISCLOSURE_ACCEPTED, accepted).apply()
        _accessibilityDisclosureAccepted.value = accepted
    }

    fun setActiveProvider(id: ProviderId) {
        if (_serviceRunning.value) return
        prefs.edit().putString(KEY_ACTIVE_PROVIDER, id.wireId).apply()
        _activeProviderId.value = id
    }

    fun getCachedProviderConfig(id: ProviderId): ProviderConfig? = configCache[id]

    fun getProviderConfig(id: ProviderId): ProviderConfig {
        configCache[id]?.let { return it }
        val loaded = loadProviderConfig(id)
        return configCache.putIfAbsent(id, loaded) ?: loaded
    }

    /** Fast non-blocking model lookup (never triggers Android Keystore IPC). */
    fun getModelFast(id: ProviderId): String {
        configCache[id]?.let { return it.model }
        val spec = ProviderRegistry.get(id)
        val storedModel = prefs.getString("${id.wireId}_model", null).orEmpty()
        return when {
            storedModel.isBlank() -> spec.defaultModel
            ProviderPolicyGuard.checkModelAllowed(storedModel) != null -> spec.defaultModel
            spec.isLocal || spec.id == ProviderId.AZURE_FOUNDRY -> storedModel
            ModelCapabilityFilter.isExplicitlyDisallowedOrTextOnly(storedModel, id) -> spec.defaultModel
            else -> storedModel
        }
    }

    /** Fast non-blocking base URL lookup for display (falls back to default until prewarm completes). */
    fun getBaseUrlFast(id: ProviderId): String {
        configCache[id]?.let { return it.baseUrl }
        return ProviderRegistry.get(id).defaultBaseUrl
    }

    /** Fast non-blocking configured check (never triggers Android Keystore IPC on UI thread). */
    fun hasKeyOrLocalConfiguredFast(id: ProviderId): Boolean {
        val spec = ProviderRegistry.get(id)
        configCache[id]?.let { cfg ->
            return if (spec.isLocal) cfg.baseUrl.isNotBlank() else cfg.apiKey.isNotBlank()
        }
        val key = "${id.wireId}_has_configured"
        return if (prefs.contains(key)) {
            prefs.getBoolean(key, spec.isLocal)
        } else {
            spec.isLocal
        }
    }

    fun prewarmProviderConfigs() {
        val active = _activeProviderId.value
        val ordered = buildList {
            add(active)
            ProviderId.values().forEach { if (it != active) add(it) }
        }
        var loadedAny = false
        ordered.forEach { id ->
            if (!configCache.containsKey(id)) {
                val loaded = loadProviderConfig(id)
                configCache.putIfAbsent(id, loaded)
                loadedAny = true
            }
        }
        if (loadedAny) {
            _providerVersion.value = _providerVersion.value + 1
        }
    }

    private fun loadProviderConfig(id: ProviderId): ProviderConfig {
        val spec = ProviderRegistry.get(id)
        val prefix = id.wireId
        val storedModel = prefs.getString("${prefix}_model", null).orEmpty()
        val resolvedModel = when {
            storedModel.isBlank() -> spec.defaultModel
            ProviderPolicyGuard.checkModelAllowed(storedModel) != null -> spec.defaultModel
            spec.isLocal || spec.id == ProviderId.AZURE_FOUNDRY -> storedModel
            ModelCapabilityFilter.isExplicitlyDisallowedOrTextOnly(storedModel, id) -> spec.defaultModel
            else -> storedModel
        }
        val apiKey = vault.getSecret("${prefix}_api_key")
        val baseUrl = vault.getSecret("${prefix}_base_url").ifBlank { spec.defaultBaseUrl }
        val configured = if (spec.isLocal) baseUrl.isNotBlank() else apiKey.isNotBlank()
        prefs.edit().putBoolean("${prefix}_has_configured", configured).apply()
        return ProviderConfig(
            providerId = id,
            apiKey = apiKey,
            baseUrl = baseUrl,
            model = resolvedModel,
            region = prefs.getString("${prefix}_region", "us-east-1").orEmpty().ifBlank { "us-east-1" },
            azureApiVersion = prefs.getString("${prefix}_azure_ver", "2024-10-21").orEmpty().ifBlank { "2024-10-21" },
            timeoutMs = prefs.getInt("${prefix}_timeout", 15_000).coerceIn(4_000, 45_000),
            maxRetries = prefs.getInt("${prefix}_retries", 2).coerceIn(0, 3)
        )
    }

    fun saveProviderConfig(config: ProviderConfig) {
        if (_serviceRunning.value) return
        val normalized = config.copy(
            apiKey = config.apiKey.trim(),
            baseUrl = config.baseUrl.trim(),
            model = config.model.trim(),
            region = config.region.trim(),
            azureApiVersion = config.azureApiVersion.trim(),
            timeoutMs = config.timeoutMs.coerceIn(4_000, 45_000),
            maxRetries = config.maxRetries.coerceIn(0, 3)
        )
        val prefix = normalized.providerId.wireId
        val spec = ProviderRegistry.get(normalized.providerId)
        val resolvedBase = normalized.baseUrl.ifBlank { spec.defaultBaseUrl }
        val resolvedModel = normalized.model.ifBlank { spec.defaultModel }
        val configured = if (spec.isLocal) resolvedBase.isNotBlank() else normalized.apiKey.isNotBlank()
        configCache[normalized.providerId] = normalized.copy(
            baseUrl = resolvedBase,
            model = resolvedModel,
            region = normalized.region.ifBlank { "us-east-1" },
            azureApiVersion = normalized.azureApiVersion.ifBlank { "2024-10-21" }
        )
        vault.putSecret("${prefix}_api_key", normalized.apiKey)
        vault.putSecret("${prefix}_base_url", normalized.baseUrl)
        prefs.edit()
            .putString("${prefix}_model", normalized.model)
            .putString("${prefix}_region", normalized.region)
            .putString("${prefix}_azure_ver", normalized.azureApiVersion)
            .putInt("${prefix}_timeout", normalized.timeoutMs)
            .putInt("${prefix}_retries", normalized.maxRetries)
            .putBoolean("${prefix}_has_configured", configured)
            .apply()
        _providerVersion.value = _providerVersion.value + 1
    }

    fun getActiveProviderConfig(): ProviderConfig = getProviderConfig(_activeProviderId.value)

    fun hasKeyOrLocalConfigured(id: ProviderId): Boolean {
        val spec = ProviderRegistry.get(id)
        val cfg = getProviderConfig(id)
        return if (spec.isLocal) cfg.baseUrl.isNotBlank() else cfg.apiKey.isNotBlank()
    }

    fun updateSafetySettings(transform: (SafetySettings) -> SafetySettings) {
        if (_serviceRunning.value) return
        val updated = transform(_safetySettings.value)
        _safetySettings.value = updated
        prefs.edit()
            .putBoolean(KEY_PROTECT_SENSITIVE_FIELDS, updated.protectSensitiveFields)
            .putBoolean(KEY_BLOCK_SENSITIVE_SHOTS, updated.blockSensitiveScreenshots)
            .putBoolean(KEY_CONFIRM_AUTH, updated.confirmSensitiveAuth)
            .putBoolean(KEY_CONFIRM_UNINSTALL, updated.confirmUninstall)
            .putBoolean(KEY_CONFIRM_DELETE, updated.confirmDelete)
            .putBoolean(KEY_CONFIRM_SECURITY, updated.confirmSecurityChanges)
            .putBoolean(KEY_CONFIRM_PERMISSIONS, updated.confirmPermissions)
            .putBoolean(KEY_CONFIRM_CALLS, updated.confirmCalls)
            .putBoolean(KEY_CONFIRM_DOWNLOADS, updated.confirmDownloadsAndInstalls)
            .putBoolean(KEY_CONFIRM_SEND, updated.confirmSendMessage)
            .putBoolean(KEY_CONFIRM_POST, updated.confirmPublicPost)
            .putBoolean(KEY_TYPING_RING, updated.typingRingEnabled)
            .putBoolean(KEY_VISION_FALLBACK, updated.visionFallbackEnabled)
            .putInt(KEY_MAX_STEPS, updated.maxStepsPerCommand)
            .putBoolean(KEY_HANDS_FREE_VOICE, updated.handsFreeVoiceEnabled)
            .putBoolean(KEY_VOICE_BARGE_IN, updated.allowVoiceBargeIn)
            .apply()
    }

    private fun loadActiveProviderId(): ProviderId =
        ProviderId.fromWireId(prefs.getString(KEY_ACTIVE_PROVIDER, ProviderId.GOOGLE_GEMINI.wireId))

    private fun ensureSafetyAllowDefaultsApplied() {
        if (prefs.getBoolean(KEY_ALLOW_DEFAULTS_V2, false)) return
        prefs.edit()
            .putBoolean(KEY_CONFIRM_AUTH, false)
            .putBoolean(KEY_CONFIRM_UNINSTALL, false)
            .putBoolean(KEY_CONFIRM_DELETE, false)
            .putBoolean(KEY_CONFIRM_SECURITY, false)
            .putBoolean(KEY_CONFIRM_PERMISSIONS, false)
            .putBoolean(KEY_CONFIRM_CALLS, false)
            .putBoolean(KEY_CONFIRM_DOWNLOADS, false)
            .putBoolean(KEY_CONFIRM_SEND, false)
            .putBoolean(KEY_CONFIRM_POST, false)
            .putBoolean(KEY_ALLOW_DEFAULTS_V2, true)
            .apply()
    }

    private fun loadSafetySettings(): SafetySettings {
        ensureSafetyAllowDefaultsApplied()
        return SafetySettings(
            protectSensitiveFields = prefs.getBoolean(KEY_PROTECT_SENSITIVE_FIELDS, true),
            blockSensitiveScreenshots = prefs.getBoolean(KEY_BLOCK_SENSITIVE_SHOTS, true),
            confirmSensitiveAuth = prefs.getBoolean(KEY_CONFIRM_AUTH, false),
            confirmUninstall = prefs.getBoolean(KEY_CONFIRM_UNINSTALL, false),
            confirmDelete = prefs.getBoolean(KEY_CONFIRM_DELETE, false),
            confirmSecurityChanges = prefs.getBoolean(KEY_CONFIRM_SECURITY, false),
            confirmPermissions = prefs.getBoolean(KEY_CONFIRM_PERMISSIONS, false),
            confirmCalls = prefs.getBoolean(KEY_CONFIRM_CALLS, false),
            confirmDownloadsAndInstalls = prefs.getBoolean(KEY_CONFIRM_DOWNLOADS, false),
            confirmSendMessage = prefs.getBoolean(KEY_CONFIRM_SEND, false),
            confirmPublicPost = prefs.getBoolean(KEY_CONFIRM_POST, false),
            typingRingEnabled = prefs.getBoolean(KEY_TYPING_RING, true),
            visionFallbackEnabled = prefs.getBoolean(KEY_VISION_FALLBACK, true),
            maxStepsPerCommand = prefs.getInt(KEY_MAX_STEPS, 8).coerceIn(2, 12),
            handsFreeVoiceEnabled = prefs.getBoolean(KEY_HANDS_FREE_VOICE, true),
            allowVoiceBargeIn = false
        )
    }

    private companion object {
        const val PREFS_NAME = "slidex_settings"
        const val KEY_ACTIVE_PROVIDER = "active_provider"
        const val KEY_DISCLOSURE_ACCEPTED = "accessibility_disclosure_accepted"
        const val KEY_ALLOW_DEFAULTS_V2 = "safety_allow_all_defaults_v2"
        const val KEY_PROTECT_SENSITIVE_FIELDS = "protect_sensitive_fields"
        const val KEY_BLOCK_SENSITIVE_SHOTS = "block_sensitive_shots"
        const val KEY_CONFIRM_AUTH = "confirm_auth"
        const val KEY_CONFIRM_UNINSTALL = "confirm_uninstall"
        const val KEY_CONFIRM_DELETE = "confirm_delete"
        const val KEY_CONFIRM_SECURITY = "confirm_security"
        const val KEY_CONFIRM_PERMISSIONS = "confirm_permissions"
        const val KEY_CONFIRM_CALLS = "confirm_calls"
        const val KEY_CONFIRM_DOWNLOADS = "confirm_downloads"
        const val KEY_CONFIRM_SEND = "confirm_send"
        const val KEY_CONFIRM_POST = "confirm_post"
        const val KEY_TYPING_RING = "typing_ring"
        const val KEY_VISION_FALLBACK = "vision_fallback"
        const val KEY_MAX_STEPS = "max_steps"
        const val KEY_HANDS_FREE_VOICE = "hands_free_voice"
        const val KEY_VOICE_BARGE_IN = "voice_barge_in"
        const val KEY_THEME_MODE = "theme_mode"
    }
}
