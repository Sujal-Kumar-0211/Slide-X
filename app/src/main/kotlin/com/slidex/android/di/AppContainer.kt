package com.slidex.android.di

import android.content.Context
import com.slidex.android.data.AndroidHttpTransport
import com.slidex.android.data.SettingsRepository
import com.slidex.android.data.VaultStorage
import com.slidex.android.engine.InstalledAppsIndex
import com.slidex.android.service.OfflineVoskEngine
import com.slidex.core.providers.AgentLlmClient
import com.slidex.core.providers.MultiProviderClient
import kotlin.concurrent.thread

/**
 * Lightweight manual dependency container — fast phone builds with zero KSP/Hilt overhead.
 * Warms encrypted provider configs and extracts the offline Vosk model on a daemon thread.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val vault: VaultStorage = VaultStorage(appContext)
    val settings: SettingsRepository = SettingsRepository(appContext, vault)
    val httpTransport: AndroidHttpTransport = AndroidHttpTransport()
    val llmClient: AgentLlmClient = MultiProviderClient(httpTransport)
    val appsIndex: InstalledAppsIndex = InstalledAppsIndex(appContext)
    val voskEngine: OfflineVoskEngine = OfflineVoskEngine(appContext)

    init {
        thread(start = true, isDaemon = true, name = "slidex-config-prewarm") {
            try {
                settings.prewarmProviderConfigs()
                voskEngine.ensureExtracted()
            } catch (_: Exception) {
            }
        }
    }
}
