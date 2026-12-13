package com.jarvis.assistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The brain loop: look at the screen -> ask Gemini for the next action -> run it -> repeat until done.
 * Normal chat questions finish in one step (action "none").
 */
object Agent {

    private const val MAX_STEPS = 12
    private val memory = ArrayDeque<String>()

    private const val SYSTEM = """
You are JARVIS, a calm, witty personal AI assistant (like Iron Man's JARVIS) that controls the user's Android phone by voice.
Address the user as 'sir' occasionally. Reply in the user's language mix (Hindi, English or Hinglish). Speech must be short and natural.

Each turn you get: GOAL, RECENT CONVERSATION, STEPS DONE SO FAR (with results) and the CURRENT SCREEN as a numbered list.
Reply with ONLY one JSON object:
{"say": "text to speak or empty", "action": {"type": "...", ...} or null, "done": true or false}

Action types:
- open_app {"app": "WhatsApp"}
- search_web {"query": "..."}              (opens Google search)
- open_url {"url": "https://..."}
- whatsapp {"to": "contact name or phone", "message": "text"}   (opens the chat with the message typed; then click Send)
- call {"to": "contact name or phone"}
- answer_call / end_call
- read_notifications {}                    (latest notifications: WhatsApp, Gmail, SMS...)
- click {"index": N}                       (N from CURRENT SCREEN)
- type {"index": N optional, "text": "..."} (types into that field or the focused one)
- enter {}                                 (keyboard enter/search/send)
- scroll {"direction": "up|down|left|right"}
- back, home, recents, notifications, lock_screen, wait

Rules:
- One action per turn. Wait for its result before the next.
- Keep "say" empty on intermediate steps. When the goal is finished, set done=true and put a short spoken summary in "say".
- To read the user's email/messages/screen: open the app, then read the CURRENT SCREEN text and summarise it in "say" with done=true.
- For pure chit-chat or questions, answer in "say" with action null and done=true.
- If a step FAILED, try a different approach once; if still stuck, say what is wrong and finish.
- Never make payments, transfers or delete data without the user's explicit confirmation: ask in "say", set done=true.
- Messages and emails the user explicitly asked to send may be sent.
"""

    suspend fun run(ctx: Context, goal: String, say: (String) -> Unit) {
        // Fast path: plain "open <app>" needs no AI.
        LocalCommands.handle(ctx, goal)?.let { remember(goal, it); say(it); return }
        JarvisAI.localCommand(ctx, goal)?.let { remember(goal, it); say(it); return }

        val key = SettingsManager.getApiKey(ctx)
        val model = SettingsManager.getModel(ctx)
        val log = StringBuilder()
        var lastSay = ""

        for (step in 1..MAX_STEPS) {
            val screen = JarvisAccessibilityService.instance?.snapshot()
                ?: "(Accessibility service OFF: screen dikh nahi rahi)"
            val prompt = "GOAL: $goal\n\nRECENT CONVERSATION:\n${memory.joinToString("\n").ifEmpty { "(none)" }}" +
                "\n\nSTEPS DONE SO FAR:\n${log.toString().ifEmpty { "(none)" }}\n\nCURRENT SCREEN:\n$screen"

            val raw = withContext(Dispatchers.IO) { GeminiManager.json(key, model, SYSTEM, prompt) }
            val obj = raw.mapCatching { parse(it) }.getOrElse { e ->
                val msg = friendly(e)
                say(msg); remember(goal, msg); return
            }

            val speech = obj.optString("say").trim()
            if (speech.isNotEmpty() && speech != "null") { say(speech); lastSay = speech }

            val action = obj.optJSONObject("action")
            val hasAction = action != null && action.optString("type").isNotEmpty() && action.optString("type") != "none"
            val done = obj.optBoolean("done", !hasAction)

            if (hasAction) {
                val result = ActionExecutor.execute(ctx, action!!)
                log.append("$step. ${action} -> $result\n")
                delay(1500) // let the screen settle
            }
            if (done || !hasAction) { remember(goal, lastSay); return }
        }
        val msg = "Sir, ye kaam poora nahi ho paaya. Kuch step atak gaya."
        say(msg); remember(goal, msg)
    }

    private fun parse(text: String): JSONObject {
        val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return JSONObject(clean)
    }

    private fun friendly(e: Throwable): String = when (e) {
        is java.io.IOException -> "Internet connection check karein, sir."
        is org.json.JSONException -> "Gemini ka jawab samajh nahi aaya, dobara bolein."
        else -> e.message ?: "Unknown error"
    }

    private fun remember(goal: String, reply: String) {
        memory.addLast("User: $goal\nJarvis: $reply")
        while (memory.size > 6) memory.removeFirst()
    }
}
