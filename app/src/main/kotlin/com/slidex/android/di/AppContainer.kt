package com.slidex.android.di

import android.content.Context
import com.slidex.android.data.AndroidHttpTransport
import com.slidex.android.data.SettingsRepository
import com.slidex.android.data.VaultStorage
import com.slidex.android.engine.InstalledAppsIndex
import com.slidex.core.providers.AgentLlmClient
import com.slidex.core.providers.MultiProviderClient

/**
 * Lightweight manual dependency container — fast phone builds with zero KSP/Hilt overhead.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val vault: VaultStorage = VaultStorage(appContext)
    val settings: SettingsRepository = SettingsRepository(appContext, vault)
    val httpTransport: AndroidHttpTransport = AndroidHttpTransport()
    val llmClient: AgentLlmClient = MultiProviderClient(httpTransport)
    val appsIndex: InstalledAppsIndex = InstalledAppsIndex(appContext)
}
