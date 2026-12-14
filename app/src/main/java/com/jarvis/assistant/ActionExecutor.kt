package com.jarvis.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SmsManager
import android.telecom.TelecomManager
import org.json.JSONObject
import java.net.URLEncoder

/** Runs one action chosen by the Agent and returns a short result text for the next step. */
object ActionExecutor {

    private const val NO_ACC = "FAILED: Accessibility service OFF hai. Settings > Accessibility > JARVIS ON karna hoga."

    fun execute(ctx: Context, a: JSONObject): String = try {
        val acc = JarvisAccessibilityService.instance
        when (val type = a.optString("type")) {
            "open_app" -> {
                val app = AppController.find(ctx, a.optString("app"))
                if (app == null) "FAILED: app nahi mila"
                else if (AppController.launch(ctx, app.packageName)) "opened ${app.label}" else "FAILED: ${app.label} open nahi hua"
            }
            "search_web" -> {
                val q = URLEncoder.encode(a.optString("query"), "UTF-8")
                view(ctx, "https://www.google.com/search?q=$q")
            }
            "open_url" -> view(ctx, a.optString("url"))
            "whatsapp" -> whatsapp(ctx, a.optString("to"), a.optString("message"))
            "sms" -> sms(ctx, a.optString("to"), a.optString("message"))
            "remember" -> { Memory.addFact(ctx, a.optString("fact")); "yaad kar liya" }
            "call" -> call(ctx, a.optString("to"))
            "answer_call" -> telecom(ctx, accept = true)
            "end_call" -> telecom(ctx, accept = false)
            "read_notifications" -> JarvisNotificationListener.summary()
            "wait" -> "waited"
            "click" -> if (acc == null) NO_ACC else if (acc.click(a.optInt("index", -1))) "clicked" else "FAILED: click nahi hua"
            "type" -> if (acc == null) NO_ACC else {
                val idx = if (a.has("index")) a.optInt("index") else null
                if (acc.type(idx, a.optString("text"))) "typed" else "FAILED: koi input field nahi mila"
            }
            "enter" -> if (acc == null) NO_ACC else if (acc.enter()) "enter pressed" else "FAILED: enter nahi hua, Send/Search button click karo"
            "scroll" -> if (acc == null) NO_ACC else if (acc.scroll(a.optString("direction", "down"))) "scrolled" else "FAILED: scroll nahi hua"
            "back" -> if (acc == null) NO_ACC else { acc.back(); "back" }
            "home" -> if (acc == null) NO_ACC else { acc.home(); "home" }
            "recents" -> if (acc == null) NO_ACC else { acc.recents(); "recents" }
            "notifications" -> if (acc == null) NO_ACC else { acc.notifications(); "notification panel opened" }
            "lock_screen" -> if (acc == null) NO_ACC else if (acc.lockScreen()) "screen locked" else "FAILED: lock nahi hua"
            else -> "FAILED: unknown action '$type'"
        }
    } catch (e: Exception) {
        "FAILED: ${e.message}"
    }

    private fun view(ctx: Context, url: String): String =
        if (AppController.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)))) "opened $url"
        else "FAILED: link open nahi hua. 'Display over other apps' permission ON karein."

    private fun whatsapp(ctx: Context, to: String, message: String): String {
        var num = findNumber(ctx, to) ?: return "FAILED: '$to' ka number nahi mila. WhatsApp kholkar search se dhoondo."
        num = num.filter { it.isDigit() }
        if (num.length == 10) num = "91$num"
        val uri = Uri.parse("https://wa.me/$num?text=" + URLEncoder.encode(message, "UTF-8"))
        val withPkg = Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")
        val ok = AppController.start(ctx, withPkg) || AppController.start(ctx, Intent(Intent.ACTION_VIEW, uri))
        return if (ok) "WhatsApp chat khul gayi, message likha hua hai. Ab Send button click karo."
        else "FAILED: WhatsApp open nahi hua"
    }

    private fun sms(ctx: Context, to: String, message: String): String {
        if (message.isBlank()) return "FAILED: message khaali hai"
        val num = findNumber(ctx, to) ?: return "FAILED: '$to' ka number nahi mila"
        if (ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
            return "FAILED: SMS permission nahi hai. App ke Settings me SMS permission dein."
        return try {
            val sm = (if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault())
                ?: return "FAILED: SMS service nahi mila"
            sm.sendMultipartTextMessage(num, null, sm.divideMessage(message), null, null)
            "SMS bhej diya"
        } catch (e: Exception) {
            "FAILED: SMS nahi gaya: ${e.message}"
        }
    }

    private fun call(ctx: Context, to: String): String {
        val num = findNumber(ctx, to) ?: return "FAILED: '$to' ka number nahi mila"
        val granted = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$num"))
        return if (AppController.start(ctx, intent)) (if (granted) "calling $num" else "dialer khul gaya") else "FAILED: call nahi laga"
    }

    private fun telecom(ctx: Context, accept: Boolean): String {
        if (ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED)
            return "FAILED: ANSWER_PHONE_CALLS permission nahi hai"
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        return if (accept) {
            tm.acceptRingingCall(); "call utha liya"
        } else if (Build.VERSION.SDK_INT >= 28) {
            if (tm.endCall()) "call kaat diya" else "FAILED: koi active call nahi"
        } else "FAILED: Android version purana hai"
    }

    private fun findNumber(ctx: Context, nameOrNumber: String): String? {
        val q = nameOrNumber.trim()
        if (q.isEmpty()) return null
        if (q.none { it.isLetter() } && q.count { it.isDigit() } >= 7) return q.filter { it.isDigit() || it == '+' }
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$q%"), null
        )?.use { if (it.moveToFirst()) return it.getString(0) }
        return null
    }
}
