package com.mira.connector.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.mira.connector.core.AgentRuntime
import com.mira.connector.core.UiElement

class AgentAccessibilityService : AccessibilityService() {

    // Guard sensitive banking, payment, and password manager packages
    private val blockedPackages = setOf(
        "com.bKash.customerapp",
        "com.konasl.nagad",
        "com.dbbl.nexus.pay",
        "com.google.android.apps.walletnfcrel",
        "com.android.vending",
        "com.lastpass.lpandroid",
        "com.x8bit.bitwarden",
        "com.agilebits.onepassword",
        "com.google.android.gms.auth"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AgentRuntime.setAccessibilityConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // On-demand reads keep CPU and battery usage minimal on normal phones
    }

    override fun onInterrupt() {
        // Nothing ongoing to cancel
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        AgentRuntime.setAccessibilityConnected(false)
    }

    private fun isCurrentAppRestricted(): Boolean {
        val pkg = rootInActiveWindow?.packageName?.toString() ?: return false
        return blockedPackages.any { pkg.equals(it, ignoreCase = true) } ||
            pkg.contains("bank", ignoreCase = true) ||
            pkg.contains("pay", ignoreCase = true) ||
            pkg.contains("password", ignoreCase = true)
    }

    fun getScreenElements(maxItems: Int = 40): Result<List<UiElement>> {
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active window available."))
        if (isCurrentAppRestricted()) {
            return Result.failure(SecurityException("Restricted sensitive app; UI reading is blocked."))
        }

        val results = mutableListOf<UiElement>()
        fun traverse(node: AccessibilityNodeInfo?) {
            if (node == null || results.size >= maxItems) return
            if (node.isPassword) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable) {
                results.add(
                    UiElement(
                        text = text.take(80),
                        contentDescription = desc.take(80),
                        className = node.className?.toString()?.substringAfterLast('.').orEmpty(),
                        clickable = node.isClickable,
                        scrollable = node.isScrollable
                    )
                )
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChild(i))
                if (results.size >= maxItems) break
            }
        }
        traverse(root)
        return Result.success(results)
    }

    fun tapText(query: String): Result<String> {
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active window available."))
        if (isCurrentAppRestricted()) {
            return Result.failure(SecurityException("Restricted sensitive app; tapping is blocked."))
        }

        val matches = root.findAccessibilityNodeInfosByText(query)
        val candidate = matches.firstOrNull { !it.isPassword }
            ?: return Result.failure(NoSuchElementException("Could not find '$query' on screen."))

        // Walk up to a clickable parent if the text node itself is not clickable
        var target: AccessibilityNodeInfo? = candidate
        while (target != null && !target.isClickable) {
            target = target.parent
        }
        val clicked = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        return if (clicked) {
            Result.success("Tapped '$query'.")
        } else {
            Result.failure(IllegalStateException("Found '$query', but it could not be clicked."))
        }
    }

    fun scroll(direction: String): Result<String> {
        if (isCurrentAppRestricted()) {
            return Result.failure(SecurityException("Restricted sensitive app; scrolling is blocked."))
        }
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels / 2f
        val cy = metrics.heightPixels / 2f
        val path = Path()
        when (direction.lowercase()) {
            "down" -> {
                path.moveTo(cx, metrics.heightPixels * 0.75f)
                path.lineTo(cx, metrics.heightPixels * 0.25f)
            }
            "up" -> {
                path.moveTo(cx, metrics.heightPixels * 0.25f)
                path.lineTo(cx, metrics.heightPixels * 0.75f)
            }
            "left" -> {
                path.moveTo(metrics.widthPixels * 0.8f, cy)
                path.lineTo(metrics.widthPixels * 0.2f, cy)
            }
            "right" -> {
                path.moveTo(metrics.widthPixels * 0.2f, cy)
                path.lineTo(metrics.widthPixels * 0.8f, cy)
            }
            else -> return Result.failure(IllegalArgumentException("Unknown direction: $direction"))
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
            .build()
        val dispatched = dispatchGesture(gesture, null, null)
        return if (dispatched) {
            Result.success("Scrolled $direction.")
        } else {
            Result.failure(IllegalStateException("Gesture dispatch failed."))
        }
    }

    fun performSystemAction(action: String): Result<String> {
        val code = when (action.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return Result.failure(IllegalArgumentException("Unknown system action: $action"))
        }
        val ok = performGlobalAction(code)
        return if (ok) Result.success("Performed $action.")
        else Result.failure(IllegalStateException("Failed to perform $action."))
    }

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
            private set
    }
}
