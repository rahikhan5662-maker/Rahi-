package com.jarvis.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Always-on JARVIS. Keeps listening in the background; when it hears "Jarvis" the blue reactor
 * light appears, Jarvis answers "Haan boss, main haazir hoon" and takes the command
 * (same sentence or right after) and hands it to the Agent.
 */
class JarvisService : Service() {

    companion object {
        const val ACTION_STOP = "com.jarvis.assistant.STOP"
        const val ACTION_HUSH = "com.jarvis.assistant.HUSH"
        private const val CHANNEL = "jarvis_service"
        private const val NOTIF_ID = 42
        private const val GREETING = "हाँ बॉस, मैं हाज़िर हूँ।"
        private const val ONLINE = "सिस्टम ऑनलाइन है, बॉस।"
        private const val BYE = "ठीक है बॉस, मैं बंद हो रहा हूँ।"
        @Volatile var running = false

        private val WAKE_WORDS = listOf(
            "jarvis", "jarvish", "jarves", "jarvic", "jarwis", "jaarvis",
            "जार्विस", "जारविस", "जारवेज", "जार्विज", "जारवीस", "जार्वीस", "जार्वि", "जारवि", "जरविस", "जारविज"
        )

        private val SHUTDOWN_PHRASES = setOf(
            "band karo", "band ho jao", "band ho ja", "shut down", "shutdown", "stop listening",
            "बंद करो", "बंद हो जाओ", "बंद हो जा", "बन्द करो"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recognizer: SpeechRecognizer? = null
    private lateinit var speaker: Speaker
    private var busy = false                  // agent is working
    private var awaitingCommand = false       // heard only "Jarvis", waiting for the command
    private var shutdownAfterSpeech = false
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        createChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        speaker = Speaker(applicationContext, scope) { onSpeakerIdle() }
        speaker.speak(ONLINE)
        // Pre-load the phrases used most so they play instantly.
        scope.launch(Dispatchers.IO) {
            runCatching {
                GeminiTts.trimCache(applicationContext)
                val key = SettingsManager.getApiKey(applicationContext)
                if (key.isNotBlank() && SettingsManager.useGeminiVoice(applicationContext)) {
                    val voice = SettingsManager.getVoice(applicationContext)
                    GeminiTts.synth(applicationContext, key, GREETING, voice)
                    GeminiTts.synth(applicationContext, key, BYE, voice)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_HUSH -> {
                speaker.stop()
                JarvisOverlay.hide()
                return START_STICKY
            }
        }
        handler.post { startCycle() }
        return START_STICKY
    }

    private fun onSpeakerIdle() {
        if (shutdownAfterSpeech) {
            stopSelf()
            return
        }
        if (!busy) {
            if (!awaitingCommand) JarvisOverlay.hide()
            startCycle(300)
        }
    }

    // ---------- Listening loop ----------

    private fun startCycle(delayMs: Long = 0) {
        handler.postDelayed({
            if (stopped || busy || speaker.isSpeaking) return@postDelayed
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return@postDelayed
            recognizer?.destroy()
            val sr = SpeechRecognizer.createSpeechRecognizer(this)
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
                    if (awaitingCommand) {
                        awaitingCommand = false
                        JarvisOverlay.hide()
                    }
                    val wait = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 2000L
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> 10_000L
                        else -> 400L
                    }
                    startCycle(wait)
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    handleHeard(text)
                }
            })
            sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, SettingsManager.getLanguage(this@JarvisService))
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            })
        }, delayMs)
    }

    private fun handleHeard(text: String) {
        if (text.isBlank()) {
            if (awaitingCommand) { awaitingCommand = false; JarvisOverlay.hide() }
            startCycle(300)
            return
        }
        val t = text.lowercase().trim()

        if (awaitingCommand) {
            awaitingCommand = false
            dispatch(t)
            return
        }
        val hit = WAKE_WORDS.firstOrNull { t.contains(it) }
        if (hit == null) { startCycle(200); return }

        JarvisOverlay.show(applicationContext)
        val cmd = t.substring(t.indexOf(hit) + hit.length).trim(' ', ',', '.', '!', '?', '।')
        if (cmd.length >= 2) {
            dispatch(cmd)
        } else {
            awaitingCommand = true
            speak(GREETING)
        }
    }

    private fun dispatch(cmd: String) {
        val c = cmd.trim(' ', ',', '.', '!', '?', '।')
        if (c in SHUTDOWN_PHRASES) {
            shutdownAfterSpeech = true
            speak(BYE)
            return
        }
        runCommand(cmd)
    }

    private fun runCommand(cmd: String) {
        busy = true
        recognizer?.destroy()
        recognizer = null
        scope.launch {
            try {
                Agent.run(applicationContext, cmd) { speak(it) }
            } catch (e: Exception) {
                speak("Boss, kuch gadbad ho gayi: ${e.message}")
            } finally {
                busy = false
                if (!speaker.isSpeaking) {
                    JarvisOverlay.hide()
                    startCycle(300)
                }
            }
        }
    }

    // ---------- Speaking ----------

    private fun speak(text: String) {
        recognizer?.destroy() // do not hear ourselves
        recognizer = null
        speaker.speak(text)
    }

    // ---------- Notification ----------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "JARVIS background", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, JarvisService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val hush = PendingIntent.getService(
            this, 2, Intent(this, JarvisService::class.java).setAction(ACTION_HUSH), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("JARVIS sun raha hai")
            .setContentText("\"Jarvis\" bolkar command dein")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Chup", hush).build())
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopped = true
        running = false
        handler.removeCallbacksAndMessages(null)
        JarvisOverlay.hide()
        recognizer?.destroy()
        if (this::speaker.isInitialized) speaker.release()
        scope.cancel()
        super.onDestroy()
    }
}
