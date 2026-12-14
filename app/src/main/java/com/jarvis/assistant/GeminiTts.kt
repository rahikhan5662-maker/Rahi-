package com.jarvis.assistant

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Deep, natural voice from Gemini TTS (same API key). Results are cached on disk so repeats are instant. */
object GeminiTts {
    private const val TAG = "JarvisTts"
    private val MODELS = listOf("gemini-2.5-flash-preview-tts", "gemini-3.1-flash-tts-preview")
    @Volatile private var modelIndex = 0
    @Volatile var lastError: String = ""

    const val SAMPLE_RATE = 24000
    val VOICES = listOf("Charon", "Algenib", "Orus", "Alnilam", "Fenrir", "Iapetus")

    private class Result(val pcm: ByteArray?, val error: String = "", val tryNextModel: Boolean = false)

    /** First sentence alone (plays fast), the rest as one chunk (fetched in parallel). */
    fun split(text: String): List<String> {
        val s = text.trim()
        val sentences = s.split(Regex("(?<=[.!?।])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (sentences.size <= 1) return listOf(s)
        return listOf(sentences.first(), sentences.drop(1).joinToString(" "))
    }

    fun synth(ctx: Context, apiKey: String, text: String, voice: String): ByteArray? {
        val file = cacheFile(ctx, text, voice)
        if (file.exists() && file.length() > 0) {
            val cached = runCatching { file.readBytes() }.getOrNull()
            if (cached != null) return cached
        }
        for (attempt in MODELS.indices) {
            val idx = (modelIndex + attempt) % MODELS.size
            val result = request(apiKey, MODELS[idx], text, voice)
            val pcm = result.pcm
            if (pcm != null) {
                modelIndex = idx
                runCatching { file.parentFile?.mkdirs(); file.writeBytes(pcm) }
                return pcm
            }
            lastError = result.error
            Log.w(TAG, result.error)
            if (!result.tryNextModel) return null
        }
        return null
    }

    private fun request(apiKey: String, model: String, text: String, voice: String): Result {
        val prompt = "Say this in a deep, calm, powerful male voice, unhurried and confident, " +
            "like a loyal AI butler: $text"
        val body = JSONObject()
            .put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            ))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                    .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val txt = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                Result(null, "Voice error $code ($model): ${txt.take(160)}", code == 404 || code == 400)
            } else {
                val data = JSONObject(txt).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
                    ?.optJSONObject("inlineData")?.optString("data").orEmpty()
                if (data.isEmpty()) Result(null, "Voice ($model): audio nahi mila", true)
                else Result(Base64.decode(data, Base64.DEFAULT))
            }
        } catch (e: Exception) {
            Result(null, "Voice ($model): ${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    private fun cacheFile(ctx: Context, text: String, voice: String): File {
        val md = MessageDigest.getInstance("SHA-1").digest("$voice|$text".toByteArray(Charsets.UTF_8))
        val hex = md.joinToString("") { "%02x".format(it) }
        return File(File(ctx.cacheDir, "tts"), "$hex.pcm")
    }

    /** Keeps the cache folder under ~40 MB by deleting the oldest files. */
    fun trimCache(ctx: Context) {
        runCatching {
            val files = File(ctx.cacheDir, "tts").listFiles()?.sortedBy { it.lastModified() } ?: return
            var total = files.sumOf { it.length() }
            for (f in files) {
                if (total <= 40L * 1024 * 1024) break
                total -= f.length()
                f.delete()
            }
        }
    }
}
