package com.jarvis.assistant

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Stores settings in encrypted storage. The API key is never hardcoded or logged. */
object SettingsManager {
    private const val FILE = "jarvis_secure_prefs"
    private const val K_KEY = "gemini_api_key"
    private const val K_MODEL = "gemini_model"
    private const val K_LANG = "voice_language"
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    const val DEFAULT_LANG = "en-IN"

    private fun prefs(ctx: Context): SharedPreferences {
        val appCtx = ctx.applicationContext
        val masterKey = MasterKey.Builder(appCtx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            appCtx,
            FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun getApiKey(ctx: Context): String = prefs(ctx).getString(K_KEY, "") ?: ""
    fun getModel(ctx: Context): String { val m = prefs(ctx).getString(K_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL; return if (m.startsWith("gemini-2")) DEFAULT_MODEL else m }
    fun getLanguage(ctx: Context): String = prefs(ctx).getString(K_LANG, DEFAULT_LANG) ?: DEFAULT_LANG

    fun save(ctx: Context, apiKey: String, model: String, language: String) {
        prefs(ctx).edit()
            .putString(K_KEY, apiKey)
            .putString(K_MODEL, model)
            .putString(K_LANG, language)
            .apply()
    }
}
