package com.slidex.android.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.slidex.core.safety.PaymentBlockPolicy

/**
 * Fast launcher app lookup using <queries> MAIN/LAUNCHER (no QUERY_ALL_PACKAGES needed).
 * Includes common Android aliases and defense-in-depth payment package blocking.
 */
class InstalledAppsIndex(private val context: Context) {

    @Volatile
    private var cachedApps: List<Pair<String, String>> = emptyList()

    private val aliases = mapOf(
        "settings" to "com.android.settings",
        "play store" to "com.android.vending",
        "playstore" to "com.android.vending",
        "youtube" to "com.google.android.youtube",
        "chrome" to "com.android.chrome",
        "whatsapp" to "com.whatsapp",
        "instagram" to "com.instagram.android",
        "telegram" to "org.telegram.messenger",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "spotify" to "com.spotify.music"
    )

    fun refresh() {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        cachedApps = resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm).toString().trim()
            if (label.isBlank()) null else label to pkg
        }.distinctBy { it.second }
    }

    fun findPackage(query: String): String? {
        if (cachedApps.isEmpty()) refresh()
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null

        aliases[q]?.let { aliasPkg ->
            if (cachedApps.any { it.second == aliasPkg } || context.packageManager.getLaunchIntentForPackage(aliasPkg) != null) {
                return aliasPkg
            }
        }

        // Exact label match first
        cachedApps.firstOrNull { it.first.lowercase() == q }?.let { return it.second }
        // Starts-with match
        cachedApps.firstOrNull { it.first.lowercase().startsWith(q) }?.let { return it.second }
        // Contains match
        cachedApps.firstOrNull { it.first.lowercase().contains(q) }?.let { return it.second }
        // Package tail match (e.g. "whatsapp" -> com.whatsapp)
        cachedApps.firstOrNull { it.second.lowercase().contains(q) }?.let { return it.second }

        // Refresh once in case user just installed an app
        refresh()
        return cachedApps.firstOrNull {
            it.first.lowercase().contains(q) || it.second.lowercase().contains(q)
        }?.second
    }

    fun launchApp(query: String): Boolean {
        val pkg = findPackage(query) ?: return false
        // Defense-in-depth: never launch blocked payment/banking packages even if called directly.
        if (PaymentBlockPolicy.isBlockedPackage(pkg)) return false
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
