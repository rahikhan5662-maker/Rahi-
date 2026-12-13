package com.jarvis.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvChat: TextView
    private lateinit var scrollChat: ScrollView
    private lateinit var etInput: EditText
    private lateinit var voice: VoiceManager

    private val micPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startListening() else setStatus("Mic permission zaroori hai.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvChat = findViewById(R.id.tvChat)
        scrollChat = findViewById(R.id.scrollChat)
        etInput = findViewById(R.id.etInput)

        voice = VoiceManager(
            this,
            onResultText = { text -> runOnUiThread { etInput.setText(text); send() } },
            onErrorText = { msg -> runOnUiThread { setStatus(msg) } }
        )

        findViewById<Button>(R.id.btnSend).setOnClickListener { send() }
        findViewById<Button>(R.id.btnMic).setOnClickListener { requestMicAndListen() }
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        appendChat("JARVIS", "Good day, sir. Main taiyaar hoon. Pehle Settings me Gemini API key daaliye.")
    }

    private fun requestMicAndListen() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) startListening() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startListening() {
        voice.language = SettingsManager.getLanguage(this)
        setStatus("🎙 Listening...")
        voice.listen()
    }

    private fun send() {
        val text = etInput.text.toString().trim()
        if (text.isEmpty()) return
        etInput.setText("")
        appendChat("You", text)
        voice.stopSpeaking()

        // Device commands run locally first. Everything else goes to Gemini.
        JarvisAI.localCommand(this, text)?.let { reply ->
            appendChat("JARVIS", reply)
            voice.speak(reply)
            setStatus("JARVIS ● Ready")
            return
        }

        setStatus("Soch raha hoon...")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val key = SettingsManager.getApiKey(this@MainActivity)
                val model = SettingsManager.getModel(this@MainActivity)
                GeminiManager.ask(key, model, text)
            }
            result
                .onSuccess { reply ->
                    appendChat("JARVIS", reply)
                    voice.language = SettingsManager.getLanguage(this@MainActivity)
                    voice.speak(reply)
                }
                .onFailure { e -> appendChat("Error", friendlyError(e)) }
            setStatus("JARVIS ● Ready")
        }
    }

    private fun friendlyError(e: Throwable): String = when (e) {
        is IOException -> "Internet connection check karein. Server tak pahunch nahi paaye. (${e.message})"
        else -> e.message ?: "Unknown error"
    }

    private fun appendChat(who: String, msg: String) {
        tvChat.append("\n$who: $msg\n")
        scrollChat.post { scrollChat.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun setStatus(s: String) {
        tvStatus.text = s
    }

    override fun onDestroy() {
        voice.release()
        super.onDestroy()
    }
}
