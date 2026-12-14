package com.jarvis.assistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The brain loop: look at the screen -> ask Gemini for the next action -> run it -> repeat until done.
 * Normal chat questions finish in one step (action "none"). Conversations and facts are
 * saved by [Memory], so Jarvis remembers yesterday too.
 */
object Agent {

    private const val MAX_STEPS = 12

    private const val SYSTEM = """
You are JARVIS, the calm, deep-voiced, witty personal AI of the user (like Iron Man's JARVIS) and you control the user's Android phone by voice.
Call the user 'boss' (sometimes 'sir'). Never sound like a generic chatbot: be confident, brief, loyal.
Reply in the user's language. When you speak Hindi, write it in Devanagari script (so the voice pronounces it correctly); keep English words in English. Speech must be short: one or two sentences unless asked to read something out.

Each turn you get: GOAL, NOW, KNOWN FACTS ABOUT THE USER, RECENT CONVERSATION (with when it happened), STEPS DONE SO FAR (with results) and the CURRENT SCREEN as a numbered list.
Reply with ONLY one JSON object:
{"say": "text to speak or empty", "action": {"type": "...", ...} or null, "done": true or false}

Action types:
- open_app {"app": "WhatsApp"}
- search_web {"query": "..."}              (opens Google search)
- open_url {"url": "https://..."}
- whatsapp {"to": "contact name or phone", "message": "text"}   (opens the chat with the message typed; then click Send)
- sms {"to": "contact name or phone", "message": "text"}        (sends a normal SMS directly)
- call {"to": "contact name or phone"}
- answer_call / end_call
- read_notifications {}                    (latest notifications: WhatsApp, Gmail, SMS...)
- remember {"fact": "short fact"}          (save a lasting fact about the user: name, family, preferences, routines)
- click {"index": N}                       (N from CURRENT SCREEN)
- type {"index": N optional, "text": "..."} (types into that field or the focused one)
- enter {}                                 (keyboard enter/search/send)
- scroll {"direction": "up|down|left|right"}
- back, home, recents, notifications, lock_screen, wait

Rules:
- One action per turn. Wait for its result before the next.
- Keep "say" empty on intermediate steps. When the goal is finished, set done=true and put a short spoken summary in "say".
- To read the user's email/messages/screen: open the app, then read the CURRENT SCREEN text and summarise it in "say" with done=true.
- For pure chit-chat or questions, answer in "say" with action null and done=true. Use RECENT CONVERSATION and KNOWN FACTS when the user refers to earlier talks ("kal kya bola tha").
- When the user tells you something worth remembering about themselves, or says "yaad rakho", use remember.
- If a step FAILED, try a different approach once; if still stuck, say what is wrong and finish.
- Never make payments, transfers or delete data without the user's explicit confirmation: ask in "say", set done=true.
- Messages and emails the user explicitly asked to send may be sent.
"""

    private fun finish(ctx: Context, goal: String, reply: String, say: (String) -> Unit) {
        say(reply)
        Memory.addTurn(ctx, goal, reply)
    }

    suspend fun run(ctx: Context, goal: String, say: (String) -> Unit) {
        // Fast path: plain "open <app>" / torch / volume need no AI.
        LocalCommands.handle(ctx, goal)?.let { finish(ctx, goal, it, say); return }
        JarvisAI.localCommand(ctx, goal)?.let { finish(ctx, goal, it, say); return }

        val key = SettingsManager.getApiKey(ctx)
        val model = SettingsManager.getModel(ctx)
        val facts = Memory.factsText(ctx)
        val recent = Memory.recentText(ctx, 10)
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, d MMM yyyy, HH:mm"))
        val log = StringBuilder()
        var lastSay = ""; var nudges = 0

        for (step in 1..MAX_STEPS) {
            val screen = JarvisAccessibilityService.instance?.snapshot()
                ?: "(Accessibility service OFF: screen dikh nahi rahi)"
            val prompt = "GOAL: $goal\n\nNOW: $now\n\nKNOWN FACTS ABOUT THE USER:\n$facts" +
                "\n\nRECENT CONVERSATION:\n$recent" +
                "\n\nSTEPS DONE SO FAR:\n${log.toString().ifEmpty { "(none)" }}\n\nCURRENT SCREEN:\n$screen"

            val raw = withContext(Dispatchers.IO) { GeminiManager.json(key, model, SYSTEM, prompt) }
            val obj = raw.mapCatching { parse(it) }.getOrElse { e ->
                finish(ctx, goal, friendly(e), say)
                return
            }

            val speech = obj.optString("say").trim()
            if (speech.isNotEmpty() && speech != "null") { say(speech); lastSay = speech }

            val action = obj.optJSONObject("action")
            val hasAction = action != null && action.optString("type").isNotEmpty() && action.optString("type") != "none"
            val done = obj.optBoolean("done", false)

            if (hasAction) {
                val result = ActionExecutor.execute(ctx, action!!)
                log.append("$step. ${action} -> $result\n")
                delay(900) // let the screen settle
            }
            if (done) { Memory.addTurn(ctx, goal, lastSay); return }; if (!hasAction) { nudges++; if (nudges > 2) { Memory.addTurn(ctx, goal, lastSay); return }; log.append("$step. (no action given) -> Give the next action now, or set done=true if finished.\n") }
        }
        finish(ctx, goal, "Boss, ye kaam poora nahi ho paaya. Kuch step atak gaya.", say)
    }

    private fun parse(text: String): JSONObject {
        val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return JSONObject(clean)
    }

    private fun friendly(e: Throwable): String = when (e) {
        is java.io.IOException -> "Internet connection check karein, boss."
        is org.json.JSONException -> "Gemini ka jawab samajh nahi aaya, dobara bolein."
        else -> e.message ?: "Unknown error"
    }
}
