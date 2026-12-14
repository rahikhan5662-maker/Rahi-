package com.jarvis.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Gemini REST client with short conversation memory. */
object GeminiManager {

    private const val MAX_TURNS = 12
    private val history = mutableListOf<Pair<String, String>>() // role to text

    private const val SYSTEM_PROMPT =
        "You are JARVIS, a calm, witty personal AI assistant inspired by Iron Man's JARVIS. " +
        "Address the user as 'sir' occasionally. Reply in the same language mix the user uses " +
        "(Hindi, English or Hinglish). Keep answers short and natural, suitable for speaking aloud."

    fun clearHistory() = history.clear()

    fun ask(apiKey: String, model: String, userText: String): Result<String> = runCatching {
        history.add("user" to userText)
        val reply = call(apiKey, model, buildConversationBody())
        history.add("model" to reply)
        while (history.size > MAX_TURNS * 2) history.removeAt(0)
        reply
    }.onFailure { history.removeLastOrNull() }

    fun testConnection(apiKey: String, model: String): Result<String> = runCatching {
        val body = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put("role", "user").put(
                    "parts", JSONArray().put(JSONObject().put("text", "Reply with only the word OK."))
                )
            )
        )
        call(apiKey, model, body)
    }

    /** One-shot call that must return JSON. Used by the Agent to decide the next phone action. */
    fun json(apiKey: String, model: String, system: String, userText: String): Result<String> = runCatching {
        val gen = JSONObject()
            .put("temperature", 0.3)
            .put("maxOutputTokens", 2048)
            .put("responseMimeType", "application/json")
        // 2.5-flash can skip "thinking" (faster, cheaper); other models do not accept this setting.
        if (model.startsWith("gemini-2.5-flash")) gen.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put(
                "parts", JSONArray().put(JSONObject().put("text", system))
            ))
            .put("contents", JSONArray().put(
                JSONObject().put("role", "user").put(
                    "parts", JSONArray().put(JSONObject().put("text", userText))
                )
            ))
            .put("generationConfig", gen)
        call(apiKey, model, body)
    }

    private fun buildConversationBody(): JSONObject {
        val contents = JSONArray()
        history.forEach { (role, text) ->
            contents.put(
                JSONObject().put("role", role).put(
                    "parts", JSONArray().put(JSONObject().put("text", text))
                )
            )
        }
        return JSONObject()
            .put("systemInstruction", JSONObject().put(
                "parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT))
            ))
            .put("contents", contents)
            .put("generationConfig", JSONObject()
                .put("temperature", 0.7)
                .put("maxOutputTokens", 1024))
    }

    private fun call(apiKey: String, model: String, body: JSONObject): String {
        require(apiKey.isNotBlank()) { "API key set nahi hai. Settings me Gemini key daalein." }
        if (model.startsWith("gemini-2.5-flash")) { val gc = body.optJSONObject("generationConfig") ?: JSONObject(); gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0)); body.put("generationConfig", gc) }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            // Key goes in a header, not the URL, so it does not show up in logs.
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }
                    .getOrDefault(text.take(200))
                throw IllegalStateException("Gemini error $code: $msg")
            }

            val json = JSONObject(text)
            val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
                ?: throw IllegalStateException("Gemini ne jawab nahi diya (safety filter ho sakta hai).")
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("Gemini ka response khaali hai.")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
            return sb.toString().trim()
        } finally {
            conn.disconnect()
        }
    }
}
