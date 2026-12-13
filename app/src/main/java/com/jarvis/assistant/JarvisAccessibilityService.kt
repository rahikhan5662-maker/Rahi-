package com.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Reads the screen and performs taps, typing, scrolling and global actions. */
class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: JarvisAccessibilityService? = null
        private const val MAX_ELEMENTS = 120
    }

    private var nodes: List<AccessibilityNodeInfo> = emptyList()

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    // ---------- Reading the screen ----------

    /** Returns a numbered text list of what is on screen. Indexes are used by click() and type(). */
    fun snapshot(): String {
        val root = rootInActiveWindow ?: return "(screen not readable right now)"
        val list = ArrayList<AccessibilityNodeInfo>()
        val sb = StringBuilder("Current app: ${root.packageName}\n")
        walk(root, list, sb, 0)
        nodes = list
        if (list.isEmpty()) sb.append("(no readable elements)\n")
        return sb.toString()
    }

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, sb: StringBuilder, depth: Int) {
        if (node == null || depth > 40 || out.size >= MAX_ELEMENTS) return
        if (node.isVisibleToUser) {
            val label = (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.trim().orEmpty()
            val interesting = label.isNotEmpty() || node.isClickable || node.isEditable
            if (interesting) {
                val kind = when {
                    node.isEditable -> "input"
                    node.isClickable -> "button"
                    else -> "text"
                }
                sb.append("[${out.size}] $kind: ${label.take(100).replace('\n', ' ')}\n")
                out.add(node)
            }
        }
        for (i in 0 until node.childCount) walk(node.getChild(i), out, sb, depth + 1)
    }

    // ---------- Actions ----------

    fun click(index: Int): Boolean {
        val node = nodes.getOrNull(index) ?: return false
        var n: AccessibilityNodeInfo? = node
        var hops = 0
        while (n != null && hops < 6) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent
            hops++
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        return tap(r.centerX(), r.centerY())
    }

    fun type(index: Int?, text: String): Boolean {
        val target = (if (index != null) nodes.getOrNull(index) else null)
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: nodes.firstOrNull { it.isEditable }
            ?: return false
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** Presses the keyboard's Enter/Search/Send key on the focused field (Android 11+). */
    fun enter(): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val target = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun scroll(direction: String): Boolean {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2
        val top = (m.heightPixels * 0.30).toInt()
        val bottom = (m.heightPixels * 0.75).toInt()
        return when (direction.lowercase()) {
            "down" -> swipe(x, bottom, x, top)   // finger moves up, content moves down
            "up" -> swipe(x, top, x, bottom)
            "left" -> swipe((m.widthPixels * 0.8).toInt(), m.heightPixels / 2, (m.widthPixels * 0.2).toInt(), m.heightPixels / 2)
            "right" -> swipe((m.widthPixels * 0.2).toInt(), m.heightPixels / 2, (m.widthPixels * 0.8).toInt(), m.heightPixels / 2)
            else -> false
        }
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun notifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun lockScreen(): Boolean =
        Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    private fun tap(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        return dispatchGesture(g, null, null)
    }

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
        val path = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
            .build()
        return dispatchGesture(g, null, null)
    }
}
