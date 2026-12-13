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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Always-on JARVIS. Keeps listening in the background; when it hears "Jarvis" it takes the
 * command (said in the same sentence or right after "Yes sir?") and hands it to the Agent.
 */
class JarvisService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_STOP = "com.jarvis.assistant.STOP"
        private const val CHANNEL = "jarvis_service"
        private const val NOTIF_ID = 42
        @Volatile var running = false

        private val WAKE_WORDS = listOf(
            "jarvis", "jarvish", "jarves", "jarvic", "jarwis", "jaarvis",
            "जार्विस", "जारविस", "जारवेज", "जार्विज", "जारवीस", "जार्वीस", "जार्वि", "जारवि", "जरविस", "जारविज"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech = 0
    private var busy = false            // agent is working
    private var awaitingCommand = false // heard only "Jarvis", waiting for the command
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        tts = TextToSpeech(applicationContext, this)
        createChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.post { startCycle() }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = speechFinished()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = speechFinished()
        })
        speak("Jarvis online, sir.")
    }

    // ---------- Listening loop ----------

    private fun startCycle(delayMs: Long = 0) {
        handler.postDelayed({
            if (stopped || busy || pendingSpeech > 0) return@postDelayed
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
                    awaitingCommand = false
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
        if (text.isBlank()) { awaitingCommand = false; startCycle(300); return }
        val t = text.lowercase().trim()

        if (awaitingCommand) {
            awaitingCommand = false
            runCommand(t)
            return
        }
        val hit = WAKE_WORDS.firstOrNull { t.contains(it) }
        if (hit == null) { startCycle(200); return }

        val cmd = t.substring(t.indexOf(hit) + hit.length).trim(' ', ',', '.', '!', '?', '।')
        if (cmd.length >= 2) {
            runCommand(cmd)
        } else {
            awaitingCommand = true
            speak("हाँ बॉस")
        }
    }

    private fun runCommand(cmd: String) {
        busy = true
        recognizer?.destroy()
        recognizer = null
        scope.launch {
            try {
                Agent.run(applicationContext, cmd) { speak(it) }
            } catch (e: Exception) {
                speak("Sir, kuch gadbad ho gayi: ${e.message}")
            } finally {
                busy = false
                if (pendingSpeech == 0) startCycle(300)
            }
        }
    }

    // ---------- Speaking ----------

    private fun speak(text: String) {
        if (!ttsReady) return
        recognizer?.destroy() // do not hear ourselves
        recognizer = null
        pendingSpeech++
        tts?.language = Locale.forLanguageTag(SettingsManager.getLanguage(this))
        tts?.setSpeechRate(1.15f)
        tts?.setPitch(0.75f)
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "jarvis-${System.nanoTime()}")
    }

    private fun speechFinished() {
        handler.post {
            if (pendingSpeech > 0) pendingSpeech--
            if (pendingSpeech == 0 && !busy) startCycle(300)
        }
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
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("JARVIS sun raha hai")
            .setContentText("\"Jarvis\" bolkar command dein")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopped = true
        running = false
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        recognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
