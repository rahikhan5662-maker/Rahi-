package com.jarvis.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvChat: TextView
    private lateinit var scrollChat: ScrollView
    private lateinit var etInput: EditText
    private lateinit var voice: VoiceManager

    private lateinit var btnService: Button

    private val micPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startListening() else setStatus("Mic permission zaroori hai.")
    }

    private val allPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) startJarvisService()
        else setStatus("Mic permission ke bina Jarvis sun nahi sakta.")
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

        btnService = findViewById(R.id.btnService)
        btnService.setOnClickListener { toggleService() }
        findViewById<Button>(R.id.btnSend).setOnClickListener { send() }
        findViewById<Button>(R.id.btnMic).setOnClickListener { requestMicAndListen() }
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        appendChat("JARVIS", "Good day, sir. Main taiyaar hoon. Pehle Settings me Gemini API key daaliye, phir upar Start dabaiye.")
    }

    override fun onResume() {
        super.onResume()
        refreshServiceButton()
    }

    private fun refreshServiceButton() {
        btnService.text = if (JarvisService.running) "Stop" else "Start"
    }

    private fun toggleService() {
        if (JarvisService.running) {
            startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_STOP))
            btnService.postDelayed({ refreshServiceButton() }, 500)
            return
        }
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.SEND_SMS
        )
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        allPermissions.launch(perms.toTypedArray())
    }

    private fun startJarvisService() {
        ContextCompat.startForegroundService(this, Intent(this, JarvisService::class.java))
        setStatus("JARVIS ● Background mein sun raha hai")
        btnService.postDelayed({ refreshServiceButton() }, 500)
        if (JarvisAccessibilityService.instance == null) {
            appendChat("JARVIS", "Boss, phone control ke liye Settings me Accessibility aur Notification access ON kar dijiye.")
        }
        if (!Settings.canDrawOverlays(this)) {
            appendChat("JARVIS", "Boss, neeli reactor light ke liye Settings me 'Display over other apps' ON kijiye.")
        }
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

        setStatus("Soch raha hoon...")
        lifecycleScope.launch {
            try {
                Agent.run(applicationContext, text) { reply ->
                    appendChat("JARVIS", reply)
                    voice.language = SettingsManager.getLanguage(this@MainActivity)
                    voice.speak(reply)
                }
            } catch (e: Exception) {
                appendChat("Error", friendlyError(e))
            }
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
