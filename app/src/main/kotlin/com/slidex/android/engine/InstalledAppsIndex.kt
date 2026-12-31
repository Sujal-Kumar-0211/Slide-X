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
        "setting" to "com.android.settings",
        "सेटिंग्स" to "com.android.settings",
        "सेटिंग" to "com.android.settings",
        "play store" to "com.android.vending",
        "playstore" to "com.android.vending",
        "google play" to "com.android.vending",
        "google play store" to "com.android.vending",
        "प्ले स्टोर" to "com.android.vending",
        "प्लेस्टोर" to "com.android.vending",
        "youtube" to "com.google.android.youtube",
        "you tube" to "com.google.android.youtube",
        "yt" to "com.google.android.youtube",
        "यूट्यूब" to "com.google.android.youtube",
        "युट्यूब" to "com.google.android.youtube",
        "chrome" to "com.android.chrome",
        "google chrome" to "com.android.chrome",
        "क्रोम" to "com.android.chrome",
        "whatsapp" to "com.whatsapp",
        "whats app" to "com.whatsapp",
        "wa" to "com.whatsapp",
        "व्हाट्सएप" to "com.whatsapp",
        "व्हाट्सऐप" to "com.whatsapp",
        "वॉट्सएप" to "com.whatsapp",
        "वाट्सएप" to "com.whatsapp",
        "instagram" to "com.instagram.android",
        "insta" to "com.instagram.android",
        "इंस्टाग्राम" to "com.instagram.android",
        "इंस्टा" to "com.instagram.android",
        "facebook" to "com.facebook.katana",
        "fb" to "com.facebook.katana",
        "फेसबुक" to "com.facebook.katana",
        "telegram" to "org.telegram.messenger",
        "टेलीग्राम" to "org.telegram.messenger",
        "gmail" to "com.google.android.gm",
        "g mail" to "com.google.android.gm",
        "जीमेल" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "मैप्स" to "com.google.android.apps.maps",
        "गूगल मैप्स" to "com.google.android.apps.maps",
        "नक्शा" to "com.google.android.apps.maps",
        "naksa" to "com.google.android.apps.maps",
        "naksha" to "com.google.android.apps.maps",
        "spotify" to "com.spotify.music",
        "स्पॉटिफाई" to "com.spotify.music",
        "स्पॉटीफाई" to "com.spotify.music",
        "google photos" to "com.google.android.apps.photos"
    )

    private val labelSynonyms = mapOf(
        "कैमरा" to "camera",
        "kemra" to "camera",
        "camra" to "camera",
        "गैलरी" to "gallery",
        "galeri" to "gallery",
        "फोटो" to "photos",
        "फोटोज" to "photos",
        "तस्वीर" to "photos",
        "तस्वीरें" to "photos",
        "tasveer" to "photos",
        "tasvir" to "photos",
        "कैलकुलेटर" to "calculator",
        "क्लॉक" to "clock",
        "घड़ी" to "clock",
        "ghadi" to "clock",
        "अलार्म" to "clock",
        "कैलेंडर" to "calendar",
        "कॉन्टैक्ट्स" to "contacts",
        "कॉन्टैक्ट" to "contacts",
        "संपर्क" to "contacts",
        "sampark" to "contacts",
        "मैसेज" to "messages",
        "मैसेजेस" to "messages",
        "संदेश" to "messages",
        "sandesh" to "messages",
        "फोन" to "phone",
        "डायलर" to "phone",
        "फाइल" to "files",
        "फाइल्स" to "files",
        "फ़ाइल" to "files",
        "फ़ाइलें" to "files",
        "नोट्स" to "notes",
        "नोट" to "notes",
        "ट्विटर" to "twitter",
        "स्नैपचैट" to "snapchat",
        "नेटफ्लिक्स" to "netflix",
        "डिस्कॉर्ड" to "discord",
        "अमेज़न" to "amazon",
        "अमेजन" to "amazon",
        "फ्लिपकार्ट" to "flipkart",
        "गूगल" to "google",
        "ब्राउज़र" to "chrome",
        "ब्राउजर" to "chrome",
        "म्यूजिक" to "music",
        "म्यूज़िक" to "music",
        "संगीत" to "music",
        "sangeet" to "music"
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
            try {
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm).toString().trim()
                if (label.isBlank()) null else label to pkg
            } catch (_: Exception) {
                null
            }
        }.distinctBy { it.second }
    }

    fun findPackage(query: String): String? {
        if (cachedApps.isEmpty()) refresh()
        val rawQ = query.trim().lowercase()
        if (rawQ.isEmpty()) return null
        val q = labelSynonyms[rawQ] ?: rawQ

        aliases[rawQ]?.let { aliasPkg ->
            if (cachedApps.any { it.second == aliasPkg } || context.packageManager.getLaunchIntentForPackage(aliasPkg) != null) {
                return aliasPkg
            }
        }
        if (q != rawQ) {
            aliases[q]?.let { aliasPkg ->
                if (cachedApps.any { it.second == aliasPkg } || context.packageManager.getLaunchIntentForPackage(aliasPkg) != null) {
                    return aliasPkg
                }
            }
        }

        findBestMatch(q)?.let { return it }

        // Refresh once in case user just installed an app
        refresh()
        return findBestMatch(q)
    }

    private fun findBestMatch(q: String): String? {
        // Exact label match first
        cachedApps.firstOrNull { it.first.lowercase() == q }?.let { return it.second }
        // Starts-with label match
        cachedApps.firstOrNull { it.first.lowercase().startsWith(q) }?.let { return it.second }
        // Word-level / substring label match (avoid false hits for 1-2 char queries)
        if (q.length >= 3) {
            cachedApps.firstOrNull { it.first.lowercase().contains(q) }?.let { return it.second }
        }
        // Dot-separated package segment match (e.g. "whatsapp" -> com.whatsapp, avoiding "map" -> "sitemap")
        return cachedApps.firstOrNull { entry ->
            entry.second.lowercase().split('.').any { seg ->
                seg == q || (q.length >= 4 && seg.startsWith(q))
            }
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

    fun getAppDisplayLabel(pkg: String): String? {
        if (cachedApps.isEmpty()) refresh()
        return cachedApps.firstOrNull { it.second == pkg }?.first
    }

    fun getDefaultLauncherPackage(): String? {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(intent, 0)
            }
            resolved?.activityInfo?.packageName
        } catch (_: Exception) {
            null
        }
    }
}
