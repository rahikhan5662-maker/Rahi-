package com.jarvis.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Speech-to-text (SpeechRecognizer) and text-to-speech (TextToSpeech) in one place. */
class VoiceManager(
    private val context: Context,
    private val onResultText: (String) -> Unit,
    private val onErrorText: (String) -> Unit
) : TextToSpeech.OnInitListener {

    var language: String = SettingsManager.DEFAULT_LANG

    private var ttsReady = false
    private val tts = TextToSpeech(context.applicationContext, this)
    private var recognizer: SpeechRecognizer? = null

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
    }

    fun speak(text: String) {
        if (!ttsReady) return
        tts.language = Locale.forLanguageTag(language)
        tts.setSpeechRate(1.15f)
        tts.setPitch(0.75f)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-reply")
    }

    fun stopSpeaking() {
        tts.stop()
    }

    fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onErrorText("Is device par speech recognition available nahi hai.")
            return
        }
        recognizer?.destroy()
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                onErrorText(describe(error))
            }

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) onResultText(text) else onErrorText("Kuch sunai nahi diya, sir.")
            }
        })
        sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        })
    }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Kuch sunai nahi diya, sir."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mic permission nahi hai."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Voice recognition ke liye internet chahiye."
        else -> "Voice error code $error"
    }

    fun release() {
        recognizer?.destroy()
        tts.stop()
        tts.shutdown()
    }
}
