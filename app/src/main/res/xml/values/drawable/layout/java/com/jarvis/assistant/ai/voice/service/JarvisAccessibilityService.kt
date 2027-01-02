package com.jarvis.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class JarvisAccessibilityService : AccessibilityService() {
    companion object {
        var instance: JarvisAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    fun scroll(down: Boolean): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val startY = if (down) metrics.heightPixels * 0.72f else metrics.heightPixels * 0.28f
        val endY = if (down) metrics.heightPixels * 0.28f else metrics.heightPixels * 0.72f
        val path = Path().apply { moveTo(x, startY); lineTo(x, endY) }
        return dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
                .build(),
            null, null
        )
    }

    fun tapPoint(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                .build(),
            null, null
        )
    }

    // Reads visible labels in memory only (never saves private chats or OTPs to logs)
    fun readScreenLabels(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val labels = mutableListOf<String>()
        collectLabels(root, labels)
        return labels.distinct()
    }

    private fun collectLabels(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || out.size >= 80) return
        val txt = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (txt.isNotBlank()) out.add(txt)
        else if (desc.isNotBlank()) out.add(desc)
        for (i in 0 until node.childCount) collectLabels(node.getChild(i), out)
    }

    // Smart YouTube video selector: skips search bar, filter chips, and bottom nav
    fun tapYouTubeVideo(position: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val topCut = (screenH * 0.16f).toInt()
        val bottomCut = (screenH * 0.90f).toInt()
        val minW = (screenW * 0.55f).toInt()
        val minH = (64f * dm.density).toInt()

        val blocked = listOf(
            "search", "voice search", "clear query", "navigate up", "back",
            "more options", "action menu", "cast", "filter", "subscriptions",
            "library", "shorts", "home", "you", "create", "notifications"
        )

        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val txt = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).lowercase().trim()
            val isBadText = blocked.any { b -> txt == b || (b == "search" && txt.contains("search")) || txt.contains("voice search") || txt.contains("clear query") }
            val inVideoArea = rect.top >= topCut && rect.bottom <= bottomCut && rect.width() >= minW && rect.height() >= minH
            if (inVideoArea && !isBadText && node.isClickable && node.className?.toString() != "android.widget.EditText") {
                candidates.add(node to rect)
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)

        val sorted = candidates.sortedBy { it.second.top }
        val cards = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
        for (item in sorted) {
            val dup = cards.any { kotlin.math.abs(it.second.centerY() - item.second.centerY()) < (70f * dm.density).toInt() }
            if (!dup) cards.add(item)
        }

        if (cards.isEmpty()) {
            val p = position.lowercase()
            val yRatio = when {
                p.contains("second") || p.contains("2") || p.contains("dusra") || p.contains("next") -> 0.56f
                p.contains("third") || p.contains("3") || p.contains("teesra") || p.contains("middle") || p.contains("beech") -> 0.58f
                p.contains("bottom") || p.contains("neeche") || p.contains("last") -> 0.78f
                else -> 0.30f
            }
            return tapPoint(screenW * 0.5f, screenH * yRatio)
        }

        val p = position.lowercase()
        val chosen = when {
            p.contains("second") || p.contains("2") || p.contains("dusra") || p.contains("next") ->
                cards.getOrElse(1) { cards.last() }
            p.contains("third") || p.contains("3") || p.contains("teesra") ->
                cards.getOrElse(2) { cards.last() }
            p.contains("middle") || p.contains("beech") ->
                cards[cards.size / 2]
            p.contains("bottom") || p.contains("neeche") || p.contains("last") ->
                cards.last()
            else -> cards.first()
        }

        val clicked = chosen.first.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return if (clicked) true else tapPoint(chosen.second.centerX().toFloat(), chosen.second.centerY().toFloat())
    }

    // Finds a visible button or WhatsApp chat row by name and taps it
    fun tapText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val q = target.trim()
        if (q.isBlank()) return false
        val match = findNodeByText(root, q) ?: return false
        return clickSelfOrParent(match)
    }

    private fun findNodeByText(node: AccessibilityNodeInfo?, q: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val txt = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        if (txt.contains(q, ignoreCase = true) || desc.contains(q, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            findNodeByText(node.getChild(i), q)?.let { return it }
        }
        return null
    }

    private fun clickSelfOrParent(node: AccessibilityNodeInfo?): Boolean {
        var cur = node
        var steps = 0
        while (cur != null && steps < 6) {
            if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = cur.parent
            steps++
        }
        return false
    }

    // Types a message into the active chat input box on screen
    fun typeText(message: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val box = findEditableNode(root) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message)
        }
        return box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            findEditableNode(node.getChild(i))?.let { return it }
        }
        return null
    }

    fun tapSendButton(): Boolean = tapText("Send") || tapText("भेजें")

    fun tapAnyText(labels: List<String>): Boolean {
        for (lbl in labels) {
            if (tapText(lbl)) return true
        }
        return false
    }

    // Fast non-blocking multi-step UI automation (each step waits only ~550ms)
    fun runFastSequence(steps: List<Pair<String, List<String>>>, startDelayMs: Long = 900L) {
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        fun runAt(idx: Int, retried: Boolean) {
            if (idx >= steps.size) return
            val (op, args) = steps[idx]
            val ok = try {
                when (op) {
                    "tap_any" -> tapAnyText(args)
                    "type" -> typeText(args.firstOrNull().orEmpty())
                    "back" -> goBack()
                    "scroll_down" -> scroll(true)
                    "yt" -> tapYouTubeVideo(args.firstOrNull().orEmpty())
                    else -> false
                }
            } catch (_: Exception) { false }

            if (!ok && !retried) {
                h.postDelayed({ runAt(idx, true) }, 500L)
            } else {
                h.postDelayed({ runAt(idx + 1, false) }, 550L)
            }
        }
        h.postDelayed({ runAt(0, false) }, startDelayMs)
    }
}
