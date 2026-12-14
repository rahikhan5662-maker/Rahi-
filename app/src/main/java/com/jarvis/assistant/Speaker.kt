package com.jarvis.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * One place for all speech output. Tries Gemini's deep voice first; if that fails
 * (no internet, rate limit, bad key) it falls back to the phone's own TTS.
 * [onIdle] is called on the main thread whenever everything queued has been spoken.
 */
class Speaker(
    context: Context,
    scope: CoroutineScope,
    private val onIdle: () -> Unit
) : TextToSpeech.OnInitListener {

    private val appCtx = context.applicationContext
    private var tts: TextToSpeech? = TextToSpeech(appCtx, this)
    @Volatile private var ttsReady = false
    @Volatile private var ttsWait: CancellableContinuation<Unit>? = null

    private val queue = Channel<String>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)
    @Volatile private var gen = 0
    private val worker: Job

    val isSpeaking: Boolean get() = pending.get() > 0

    init {
        worker = scope.launch {
            for (text in queue) {
                try {
                    speakOne(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("JarvisSpeaker", "speak failed: ${e.message}")
                }
                if (pending.decrementAndGet() <= 0) {
                    pending.set(0)
                    onIdle()
                }
            }
        }
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = resumeWait()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = resumeWait()
        })
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        pending.incrementAndGet()
        queue.trySend(text)
    }

    /** Cuts off whatever is being said and drops everything queued. */
    fun stop() {
        gen++
        while (queue.tryReceive().isSuccess) pending.decrementAndGet()
        PcmPlayer.stop()
        tts?.stop()
        resumeWait()
    }

    fun release() {
        worker.cancel()
        queue.close()
        PcmPlayer.stop()
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    // ---------- internals ----------

    private suspend fun speakOne(text: String) {
        val g = gen
        val key = SettingsManager.getApiKey(appCtx)
        if (key.isBlank() || !SettingsManager.useGeminiVoice(appCtx)) {
            systemSpeak(text)
            return
        }
        val voice = SettingsManager.getVoice(appCtx)
        val parts = GeminiTts.split(text)
        coroutineScope {
            val jobs = parts.map { p -> async(Dispatchers.IO) { GeminiTts.synth(appCtx, key, p, voice) } }
            for ((i, job) in jobs.withIndex()) {
                val pcm = job.await()
                if (g != gen) {
                    jobs.forEach { it.cancel() }
                    return@coroutineScope
                }
                if (pcm != null) withContext(Dispatchers.IO) { PcmPlayer.play(pcm) }
                else systemSpeak(parts[i])
            }
        }
    }

    private suspend fun systemSpeak(text: String) {
        val t = tts
        if (t == null || !ttsReady) return
        withTimeoutOrNull(30_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                ttsWait = cont
                val hindi = text.any { it in '\u0900'..'\u097F' }
                t.language = Locale.forLanguageTag(if (hindi) "hi-IN" else SettingsManager.getLanguage(appCtx))
                t.setSpeechRate(1.0f)
                t.setPitch(0.6f)
                val r = t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jv-${System.nanoTime()}")
                if (r != TextToSpeech.SUCCESS) resumeWait()
                cont.invokeOnCancellation { ttsWait = null; t.stop() }
            }
        }
    }

    private fun resumeWait() {
        val c = ttsWait
        ttsWait = null
        if (c != null && c.isActive) c.resume(Unit)
    }
}
