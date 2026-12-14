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
    private const val K_VOICE = "tts_voice"
    private const val K_GVOICE = "use_gemini_voice"
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    const val DEFAULT_LANG = "en-IN"
    const val DEFAULT_VOICE = "Charon"

    @Volatile private var cached: SharedPreferences? = null

    private fun prefs(ctx: Context): SharedPreferences {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val appCtx = ctx.applicationContext
            val masterKey = MasterKey.Builder(appCtx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val p = EncryptedSharedPreferences.create(
                appCtx,
                FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            cached = p
            return p
        }
    }

    fun getApiKey(ctx: Context): String = prefs(ctx).getString(K_KEY, "") ?: ""
    fun getModel(ctx: Context): String {
        val m = prefs(ctx).getString(K_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        return if (m.startsWith("gemini-2")) DEFAULT_MODEL else m
    }
    fun getLanguage(ctx: Context): String = prefs(ctx).getString(K_LANG, DEFAULT_LANG) ?: DEFAULT_LANG
    fun getVoice(ctx: Context): String = prefs(ctx).getString(K_VOICE, DEFAULT_VOICE) ?: DEFAULT_VOICE
    fun useGeminiVoice(ctx: Context): Boolean = prefs(ctx).getBoolean(K_GVOICE, true)

    fun save(ctx: Context, apiKey: String, model: String, language: String, voice: String, geminiVoice: Boolean) {
        prefs(ctx).edit()
            .putString(K_KEY, apiKey)
            .putString(K_MODEL, model)
            .putString(K_LANG, language)
            .putString(K_VOICE, voice)
            .putBoolean(K_GVOICE, geminiVoice)
            .apply()
    }
}
