package com.jarvis.assistant

import android.app.Notification
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Keeps the latest notifications (WhatsApp, Gmail, SMS...) so Jarvis can read them out. */
class JarvisNotificationListener : NotificationListenerService() {

    companion object {
        private const val MAX = 30
        private val recent = ArrayList<String>()
        @Volatile var connected = false

        @Synchronized fun summary(): String =
            if (recent.isEmpty()) "(koi recent notification nahi)" else recent.takeLast(15).joinToString("\n")

        @Synchronized private fun add(line: String) {
            recent.add(line)
            while (recent.size > MAX) recent.removeAt(0)
        }

        fun isEnabled(ctx: Context): Boolean =
            Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")
                ?.contains(ctx.packageName) == true
    }

    override fun onListenerConnected() {
        connected = true
        runCatching { activeNotifications?.forEach { record(it) } }
    }

    override fun onListenerDisconnected() {
        connected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) record(sbn)
    }

    private fun record(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val app = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)
        add("$app | $title: ${text.take(200)}")
    }
}
