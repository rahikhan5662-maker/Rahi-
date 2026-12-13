package com.jarvis.assistant

import android.content.Context
import android.hardware.camera2.CameraManager
import android.media.AudioManager

object LocalCommands {
    fun handle(ctx: Context, goal: String): String? {
        val t = goal.lowercase().trim()
        if (t.length > 40) return null
        if (t.contains("torch") || t.contains("flashlight")) {
            val off = t.contains("off") || t.contains("band")
            return try {
                val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                cm.setTorchMode(cm.cameraIdList.first(), !off)
                if (off) "Torch band kar di" else "Torch on kar di"
            } catch (e: Exception) { null }
        }
        if (t.contains("volume")) {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val up = t.contains("up") || t.contains("badha") || t.contains("increase")
            val down = t.contains("down") || t.contains("kam") || t.contains("decrease")
            if (up) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); return "Volume badha diya" }
            if (down) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); return "Volume kam kar diya" }
        }
        return null
    }
}
