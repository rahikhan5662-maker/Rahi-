package com.jarvis.assistant

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** Plays raw 16-bit mono PCM. Slightly lower sample rate = deeper, heavier voice. */
object PcmPlayer {
    private const val DEPTH = 0.94f
    @Volatile private var track: AudioTrack? = null

    /** Blocks until playback ends (or stop() is called). Call from a background thread. */
    fun play(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate((GeminiTts.SAMPLE_RATE * DEPTH).toInt())
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(pcm.size)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track = t
        try {
            t.write(pcm, 0, pcm.size)
            t.play()
            val frames = pcm.size / 2
            while (t.playState == AudioTrack.PLAYSTATE_PLAYING && t.playbackHeadPosition < frames) {
                Thread.sleep(30)
            }
        } finally {
            runCatching { t.release() }
            if (track === t) track = null
        }
    }

    fun stop() {
        runCatching { track?.stop() }
    }
}
