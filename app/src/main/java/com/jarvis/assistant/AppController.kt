package com.jarvis.assistant

import android.content.Context
import android.content.Intent

/** Lists and launches installed apps that have a launcher icon. */
object AppController {

    data class AppInfo(val label: String, val packageName: String)

    fun launchable(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { AppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun find(ctx: Context, query: String): AppInfo? {
        val q = query.lowercase().trim()
        if (q.isEmpty()) return null
        val apps = launchable(ctx)
        return apps.firstOrNull { it.label.lowercase() == q }
            ?: apps.firstOrNull { it.label.lowercase().contains(q) }
    }

    fun launch(ctx: Context, packageName: String): Boolean {
        val intent = ctx.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return start(ctx, intent)
    }

    /** Starts an activity even from a background service (uses the accessibility service context when available). */
    fun start(ctx: Context, intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (JarvisAccessibilityService.instance ?: ctx).startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }
}
