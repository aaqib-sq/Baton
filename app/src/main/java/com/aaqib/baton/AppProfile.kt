package com.aaqib.baton

import android.content.Context

data class AppProfile(
    val key: String,
    val displayName: String,
    val packageName: String,
    val launchPackage: String = packageName,
    var launchActivity: String? = null
)

object AppProfiles {
    private const val PREFS = "baton_prefs"
    private const val KEY_APP_A = "selected_app_a"
    private const val KEY_APP_B = "selected_app_b"
    private const val PREFIX_ACT = "learned_act_"

    val all: List<AppProfile> = listOf(
        // Gemini UI runs inside googlequicksearchbox, but launching com.google.android.apps.bard opens Gemini directly instead of Google Search
        AppProfile("gemini", "Gemini", "com.google.android.googlequicksearchbox", "com.google.android.apps.bard"),
        AppProfile("muse", "Muse", "com.facebook.aura", "com.facebook.aura"),
        AppProfile("claude", "Claude", "com.anthropic.claude", "com.anthropic.claude"),
        AppProfile("sarvam", "Sarvam", "ai.sarvam.indus", "ai.sarvam.indus"),
        AppProfile("meta_ai", "Meta AI", "com.facebook.stella", "com.facebook.stella")
    )

    @Volatile var appAKey: String = "gemini"
    @Volatile var appBKey: String = "muse"

    fun load(context: Context) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        appAKey = sp.getString(KEY_APP_A, "gemini") ?: "gemini"
        appBKey = sp.getString(KEY_APP_B, "muse") ?: "muse"
        all.forEach { p ->
            p.launchActivity = sp.getString(PREFIX_ACT + p.key, null)
        }
    }

    fun getAppA(): AppProfile = all.firstOrNull { it.key == appAKey } ?: all[0]
    fun getAppB(): AppProfile = all.firstOrNull { it.key == appBKey } ?: all[1]

    fun cycleAppA(context: Context): AppProfile {
        val idx = all.indexOfFirst { it.key == appAKey }.coerceAtLeast(0)
        val next = all[(idx + 1) % all.size]
        appAKey = next.key
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_APP_A, appAKey).apply()
        return next
    }

    fun cycleAppB(context: Context): AppProfile {
        val idx = all.indexOfFirst { it.key == appBKey }.coerceAtLeast(0)
        val next = all[(idx + 1) % all.size]
        appBKey = next.key
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_APP_B, appBKey).apply()
        return next
    }

    fun swap(context: Context) {
        val prevA = appAKey
        appAKey = appBKey
        appBKey = prevA
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_A, appAKey)
            .putString(KEY_APP_B, appBKey)
            .apply()
    }

    fun recordLearnedActivity(context: Context, packageName: String, className: String): Boolean {
        val profile = all.firstOrNull { it.packageName == packageName } ?: return false
        if (profile.key == "gemini") return false // Always launch Gemini via com.google.android.apps.bard
        if (className.startsWith("android.") || className.startsWith("androidx.")) return false
        if (profile.launchActivity == className) return false
        profile.launchActivity = className
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(PREFIX_ACT + profile.key, className).apply()
        return true
    }
}
