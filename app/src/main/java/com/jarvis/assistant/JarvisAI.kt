package com.jarvis.assistant

import android.content.Context

/** Handles simple device commands locally. Anything else returns null and goes to Gemini. */
object JarvisAI {

    fun localCommand(ctx: Context, input: String): String? {
        val name = extractAppName(input) ?: return null
        // Unknown name (e.g. "open gmail and read mail") -> let the agent handle it.
        val app = AppController.find(ctx, name) ?: return null
        return if (AppController.launch(ctx, app.packageName)) {
            "Opening ${app.label}, sir."
        } else {
            "${app.label} ko open nahi kar paaya, sir."
        }
    }

    private fun extractAppName(input: String): String? {
        val t = input.lowercase()
            .removePrefix("hey jarvis")
            .removePrefix("jarvis")
            .trim(' ', ',', '.', '!', '?')
        val name = when {
            t.startsWith("open ") -> t.removePrefix("open ")
            t.startsWith("start ") -> t.removePrefix("start ")
            t.startsWith("kholo ") -> t.removePrefix("kholo ")
            t.endsWith(" kholo") -> t.removeSuffix(" kholo")
            t.endsWith(" khol do") -> t.removeSuffix(" khol do")
            else -> null
        }
        return name?.trim()?.takeIf { it.isNotEmpty() }
    }
}
